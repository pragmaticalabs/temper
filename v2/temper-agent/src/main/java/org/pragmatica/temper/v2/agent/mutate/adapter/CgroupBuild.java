package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.Bound;
import org.pragmatica.temper.v2.agent.mutate.Bound.Reading;
import org.pragmatica.temper.v2.agent.mutate.CgroupTree;
import org.pragmatica.temper.v2.agent.mutate.Held;
import org.pragmatica.temper.v2.agent.mutate.Launcher;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild.Fatal;
import org.pragmatica.temper.v2.agent.mutate.Reports;
import org.pragmatica.temper.v2.protocol.check.Components;


/// One build in its own sub-cgroup (MU1, MU7): the workspace's reports cleared first (a launch is refused while any remain), then opened with its memory limit, started held and released only once inside it, watched
/// until it exits. A bounded build (a mutant) whose CPU or wall time crosses the control's bound is ended by `cgroup.kill` of ITS
/// cgroup. Whatever way it ended, the cgroup is killed once more at the end (see `killedAfter`) so a daemon the build left (a
/// `setsid` child) dies with it, after its CPU and OOM counters are read. The control (no bound) is never killed by this watch. The watch polls once a second
/// in a loop.
public record CgroupBuild(CgroupTree tree,
                          Launcher launcher,
                          Reports reports,
                          Clock clock,
                          Fn1<Result<Unit>, Duration> pause) implements MutantBuild {
    private static final Duration POLL = Duration.ofSeconds(1);
    private static final Cause NO_EXIT = Causes.cause("The watch ended without an exit code");

    public CgroupBuild(CgroupTree tree,
                       Launcher launcher,
                       Reports reports,
                       Clock clock,
                       Fn1<Result<Unit>, Duration> pause) {
        this.tree = tree;
        this.launcher = launcher;
        this.reports = reports;
        this.clock = clock;
        this.pause = pause;
        Components.nonNull(this);
    }

    public static CgroupBuild cgroupBuild(CgroupTree tree,
                                          Launcher launcher,
                                          Reports reports,
                                          Clock clock,
                                          Fn1<Result<Unit>, Duration> pause) {
        return new CgroupBuild(tree, launcher, reports, clock, pause);
    }

    @Override
    public Result<BuildEnd> build(String mid, List<String> argv, Option<Bound> bound) {
        var started = clock.millis();

        return guarded(() -> launched(mid, argv, bound, started));
    }

    private Result<BuildEnd> launched(String mid, List<String> argv, Option<Bound> bound, long started) {
        return reports.clear()
                      .flatMap(_ -> tree.open(mid))
                      .flatMap(_ -> tree.start(mid, argv, launcher))
                      .flatMap(held -> killedAfter(mid,
                                                   () -> ran(mid, held, bound, started)));
    }

    private Result<BuildEnd> ran(String mid, Held held, Option<Bound> bound, long started) {
        return watched(mid, held, bound, started).flatMap(exit -> ended(mid, exit, clock.millis() - started));
    }

    /// The adapter's edge for an `Error` (`Result.lift` lets a virtual machine error through): it becomes a [Fatal] failure, so the
    /// build's cgroup is still killed and the driver can seal what has no row. The frames that held the build's data are gone here.
    private static Result<BuildEnd> guarded(Supplier<Result<BuildEnd>> run) {
        try {
            return run.get();
        } catch (Error error) {
            return Fatal.fatal(error).result();
        }
    }

    /// What `Result.lift` caught: an `Error` it did not let through is a [Fatal] too.
    private static Cause causeOf(Throwable thrown) {
        return thrown instanceof Error error
               ? Fatal.fatal(error)
               : Causes.fromThrowable(thrown);
    }

    /// The one place that owns the final kill: the sub-cgroup is killed exactly once on EVERY way out of a started build (it ended,
    /// any step of it failed, or it threw), after the run's own counters were read, and the failure is returned after the kill.
    /// BER (compensate by inverse): the kill undoes the start. A kill that fails after a run that already failed is absorbed: the
    /// run's own failure is the cause returned (the same failure either way reads as `NOT-RUN`, which carries no verdict); a kill that
    /// fails after a run that succeeded is the failure, since a daemon may still be running. Pinned by `CgroupBuildTest`.
    private Result<BuildEnd> killedAfter(String mid, ThrowingFn0<Result<BuildEnd>> run) {
        var outcome = guarded(() -> Result.lift(CgroupBuild::causeOf, run).flatMap(result -> result));

        return tree.kill(mid)
                   .fold(killFailure -> outcome.flatMap(_ -> killFailure.<BuildEnd> result()),
                         _ -> outcome);
    }

    /// The watch is a loop, one poll per iteration, so a build of any length runs in constant stack. A poll that fails ends the watch
    /// with that failure; a bound crossed ends the bound (the build is killed once and runs on unbounded to its own exit).
    private Result<Integer> watched(String mid, Held held, Option<Bound> bound, long started) {
        var limit = Result.success(bound);
        var exit = held.exitCode();

        while (exit.isEmpty() && limit.isSuccess()) {
            limit = limit.flatMap(current -> polled(mid, current, started));
            exit = held.exitCode();
        }

        return exited(limit, exit);
    }

    private static Result<Integer> exited(Result<Option<Bound>> limit, Option<Integer> exit) {
        return limit.flatMap(_ -> exit.toResult(NO_EXIT));
    }

    /// One poll: the bound still in force afterwards, `none` once it was crossed.
    private Result<Option<Bound>> polled(String mid, Option<Bound> bound, long started) {
        return reading(mid, bound, started).flatMap(reading -> reading == Reading.WITHIN
                                                               ? pause.apply(POLL)
                                                                      .map(_ -> bound)
                                                               : tree.kill(mid)
                                                                     .map(_ -> Option.<Bound> none()));
    }

    private Result<Reading> reading(String mid, Option<Bound> bound, long started) {
        return bound.fold(() -> Result.success(Reading.WITHIN),
                          limit -> tree.cpuUsec(mid)
                                       .map(cpu -> limit.read(cpu,
                                                              clock.millis() - started)));
    }

    private Result<BuildEnd> ended(String mid, int exit, long wallMillis) {
        return Result.all(tree.cpuUsec(mid),
                          tree.oomed(mid),
                          reports.collect(exit))
                     .map((cpu, oom, run) -> BuildEnd.buildEnd(run, oom, cpu, wallMillis));
    }
}
