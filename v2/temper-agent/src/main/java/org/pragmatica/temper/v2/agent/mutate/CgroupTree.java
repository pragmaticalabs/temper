package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// MU1 (D1272-1280): the unit's sub-cgroups. The driver sits in `driver/`; each mutant's build runs in `m-<mid>/` with
/// `memory.max = b - D` (`D` the driver's measured need) and its processes at `oom_score_adj` -700 under the driver's -800, so an
/// overrunning build is killed there and never the driver (N8). A mutant is ended by writing `cgroup.kill` of ITS cgroup, never
/// the unit's: the unit's would take the driver with it. Marked guesses: `cgroup.subtree_control` is written `+memory +cpu`
/// once the driver has left the unit root (cgroup v2's no-internal-process rule), and an OOM is the `oom` or the `oom_kill` counter of
/// the mutant's `memory.events.local`. Both unverified until the host step (C10).
public record CgroupTree(CgroupFs fs, long budget, long driverNeed) {
    private static final String DRIVER = "driver";
    private static final int MUTANT_OOM_SCORE_ADJ = -700;

    private static final Fn1<Cause, String> BAD_ID = Causes.forOneValue("A mutant id must be a plain name, not '%s'");

    private static final Fn1<Cause, String> NO_ROOM = Causes.forOneValue("The driver's need leaves no memory for a mutant: %s");

    public CgroupTree(CgroupFs fs, long budget, long driverNeed) {
        this.fs = fs;
        this.budget = budget;
        this.driverNeed = driverNeed;
        Components.nonNull(this);
    }

    /// The tree of a unit whose budget is `budget` bytes and whose driver needs `driverNeed`: refused when `b - D` is not above 0.
    public static Result<CgroupTree> cgroupTree(CgroupFs fs, long budget, long driverNeed) {
        return Verify.ensure(driverNeed,
                             need -> need >= 0 && budget - need > 0,
                             need -> NO_ROOM.apply("b=" + budget + " D=" + need))
                     .map(_ -> new CgroupTree(fs, budget, driverNeed));
    }

    /// The driver leaves the unit root, then the controllers are handed to the children.
    public Result<Unit> joinDriver(long pid) {
        return fs.create(DRIVER)
                 .flatMap(_ -> fs.write(DRIVER,
                                        "cgroup.procs",
                                        Long.toString(pid)))
                 .flatMap(_ -> fs.write("", "cgroup.subtree_control", "+memory +cpu"));
    }

    public Result<Unit> open(String mid) {
        return cgroup(mid).flatMap(cgroup -> fs.create(cgroup)
                                               .flatMap(_ -> fs.write(cgroup,
                                                                      "memory.max",
                                                                      Long.toString(budget - driverNeed))));
    }

    public Result<Unit> admit(String mid, long pid) {
        return cgroup(mid).flatMap(cgroup -> fs.write(cgroup,
                                                      "cgroup.procs",
                                                      Long.toString(pid)))
                     .flatMap(_ -> fs.writeProc(pid,
                                                "oom_score_adj",
                                                Integer.toString(MUTANT_OOM_SCORE_ADJ)));
    }

    /// Starts a mutant's build already inside its cgroup: the launcher is held (`Gate`), moved, and only then released, so every
    /// process the build forks is born in `m-<mid>/`. A launcher that cannot be moved or released is aborted, never released.
    public Result<Held> start(String mid, List<String> build, Launcher launcher) {
        return cgroup(mid).flatMap(_ -> launcher.launch(Gate.argv(build)))
                     .flatMap(held -> released(mid, held));
    }

    private Result<Held> released(String mid, Held held) {
        return admit(mid,
                     held.pid()).flatMap(_ -> held.release())
                    .map(_ -> held)
                    .fold(cause -> aborted(held, cause),
                          Result::success);
    }

    /// BER (compensate by inverse): the launch is undone by `abort`, and the cause that stopped it is the one returned. An abort
    /// that fails too is absorbed: the guarantee is that no mutant code ran (the launcher is blocked on `read` and never got its
    /// line), held by the unwritten pipe, which the driver's exit closes. Pinned by `anAbortThatFailsLeavesTheCauseOfTheMove...`.
    private static Result<Held> aborted(Held held, Cause cause) {
        return held.abort()
                   .mapError(_ -> cause)
                   .flatMap(_ -> cause.result());
    }

    public Result<Unit> kill(String mid) {
        return cgroup(mid).flatMap(cgroup -> fs.write(cgroup, "cgroup.kill", "1"));
    }

    /// The mutant's CPU so far, `usage_usec` of its `cpu.stat`, read through the grammar parser (`HostReadGateTest`).
    public Result<Long> cpuUsec(String mid) {
        return counter(mid, "cpu.stat", Grammar.CPU_STAT, "usage_usec");
    }

    /// Whether the mutant lost a process to memory: the `oom` counter of its `memory.events.local` (its own limit) or the `oom_kill` counter (#577: a kill by a limit above it, the unit's or the host's, leaves `oom` 0) is above 0.
    public Result<Boolean> oomed(String mid) {
        return table(mid, "memory.events.local", Grammar.MEMORY_EVENTS_LOCAL).flatMap(CgroupTree::lostToMemory);
    }

    private static Result<Boolean> lostToMemory(HostTable events) {
        return Result.all(events.plain("oom"),
                          events.plain("oom_kill"))
                     .map((oom, killed) -> oom > 0 || killed > 0);
    }

    private Result<Long> counter(String mid, String file, Grammar grammar, String key) {
        return table(mid, file, grammar).flatMap(table -> table.plain(key));
    }

    private Result<HostTable> table(String mid, String file, Grammar grammar) {
        return cgroup(mid).flatMap(cgroup -> fs.read(cgroup, file))
                     .flatMap(text -> HostText.table(grammar, text));
    }

    private static Result<String> cgroup(String mid) {
        return Verify.ensure(mid, CgroupTree::plainName, BAD_ID).map(id -> "m-" + id);
    }

    /// A plain ASCII name: a letter or digit first, then letters, digits, `_`, `.` or `-`; so `..`, `.`, a slash or a space can
    /// never take a mutant's cgroup out of the unit's directory.
    static boolean plainName(String id) {
        return ! id.isEmpty()
               && asciiAlphanumeric(id.charAt(0))
               && id.chars()
                    .allMatch(CgroupTree::nameCharacter);
    }

    private static boolean nameCharacter(int character) {
        return asciiAlphanumeric(character) || character == '_' || character == '.' || character == '-';
    }

    private static boolean asciiAlphanumeric(int character) {
        return character < 128 && Character.isLetterOrDigit(character);
    }
}
