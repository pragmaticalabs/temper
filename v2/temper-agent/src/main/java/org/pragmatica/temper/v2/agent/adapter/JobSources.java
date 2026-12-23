package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.agent.source.SourceFetch;
import org.pragmatica.temper.v2.agent.unit.PrepareState;
import org.pragmatica.temper.v2.agent.unit.Preparations;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The production source step of a job (TK3, C-SSTART-B2-SOURCE): the workspace `<workspaces>/<id>` is made from the bundle the ticket's accept names
/// (`SourceWorkspace`: fetched, size, hash, head, verify, worktree, read back), or, when the accept names none, from the sha the spec names, fetched into the mirror by name (`SourceWorkspace.fromSha`) in the mirror of the spec's repo (`<mirrors>/<repo>.git`, provisioned by the host: the
/// REQUIRED row `SourceMirror.provisioned`; a mirror that is not there fails the preparation as `NotMade`), on the agent's background worker (the executor it is given, shared with the record uploads: `UploadWorker`), so the poll never waits for it.
/// `begin` starts one preparation per ticket and returns; `state` reads it without waiting, and a preparation older than the deadline is cancelled and reads as
/// expired (`PrepareExpired`, the deadline's seal is `LOST(start-failed)`). What a leftover of an earlier preparation of the same id left (a stop after the add) is cleared
/// first (`SourceWorkspace.discarded`), so a restart that prepares again never fails on it. MARKED GUESS: the preparations are held in memory (a restart forgets them, and the
/// next `running[]` begins the preparation again, which is idempotent); the deadline of production is `AgentSeams.PREPARE_DEADLINE`; the workspace of an ended ticket is
/// not removed here (host upkeep).
public final class JobSources implements Preparations {
    private record Running(TicketId id, Future<Result<Unit>> outcome, Instant begunAt) {
        static Running running(TicketId id, Future<Result<Unit>> outcome, Instant begunAt) {
            return new Running(id, outcome, begunAt);
        }
    }

    private final SourceFetch fetch;
    private final CommandRunner git;
    private final MirrorCare care;
    private final Path mirrors;
    private final Path workspaces;
    private final Path jobs;
    private final Duration deadline;
    private final Clock clock;
    private final ExecutorService executor;
    private final Map<TicketId, Running> running = new ConcurrentHashMap<>();

    private JobSources(SourceFetch fetch,
                       CommandRunner git,
                       MirrorCare care,
                       Path mirrors,
                       Path workspaces,
                       Path jobs,
                       Duration deadline,
                       Clock clock,
                       ExecutorService executor) {
        this.fetch = fetch;
        this.git = git;
        this.care = care;
        this.mirrors = mirrors;
        this.workspaces = workspaces;
        this.jobs = jobs;
        this.deadline = deadline;
        this.clock = clock;
        this.executor = executor;
    }

    public static JobSources jobSources(SourceFetch fetch,
                                        CommandRunner git,
                                        Path mirrors,
                                        Path workspaces,
                                        Path jobs,
                                        Duration deadline,
                                        Clock clock,
                                        ExecutorService executor) {
        return jobSources(fetch, git, MirrorCare.untouched(), mirrors, workspaces, jobs, deadline, clock, executor);
    }

    /// The preparations whose git is excluded and cleared by `care`: production.
    public static JobSources jobSources(SourceFetch fetch,
                                        CommandRunner git,
                                        MirrorCare care,
                                        Path mirrors,
                                        Path workspaces,
                                        Path jobs,
                                        Duration deadline,
                                        Clock clock,
                                        ExecutorService executor) {
        return new JobSources(fetch, git, care, mirrors, workspaces, jobs, deadline, clock, executor);
    }

    @Override
    public Result<Unit> begin(TicketId id, Spec spec, Option<String> bundleSha256) {
        return Result.lift(thrown -> SourceError.NotMade.notMade("prepare",
                                                                 Causes.fromThrowable(thrown).message()),
                           (ThrowingFn0<Running>)() -> running.computeIfAbsent(id,
                                                                               key -> started(key, spec, bundleSha256)))
                     .map(_ -> unit());
    }

    private Running started(TicketId id, Spec spec, Option<String> bundleSha256) {
        return Running.running(id, executor.submit(() -> prepared(id, spec, bundleSha256)), clock.instant());
    }

    /// A ticket that cannot be prepared at all (no spec, no source in its accept): its preparation is the failure, already ended, so the seal sweep seals it in the poll that finds it.
    @Override
    public Unit rejected(TicketId id, Cause cause) {
        running.putIfAbsent(id,
                            Running.running(id, ended(cause), clock.instant()));

        return unit();
    }

    /// A future that is already done with the failure `cause`.
    private static Future<Result<Unit>> ended(Cause cause) {
        var task = new FutureTask<Result<Unit>>(() -> cause.<Unit> result());

        task.run();

        return task;
    }

    @Override
    public PrepareState state(TicketId id) {
        return Option.option(running.get(id))
                     .map(this::read)
                     .or(PrepareState.NotBegun.notBegun());
    }

    /// Forgetting a preparation that still runs cancels it: the revoke or cancel of its ticket, or the seal, ends the work and drops the entry (C-V241-R1 item 4).
    @Override
    public Unit forget(TicketId id) {
        return Option.option(running.remove(id))
                     .map(run -> run.outcome()
                                    .cancel(true))
                     .map(_ -> unit())
                     .or(unit());
    }

    private PrepareState read(Running run) {
        return run.outcome()
                  .isDone()
               ? finished(run)
               : waiting(run);
    }

    private PrepareState waiting(Running run) {
        return Duration.between(run.begunAt(),
                                clock.instant())
                       .compareTo(deadline) > 0
               ? expired(run)
               : PrepareState.Pending.pending();
    }

    /// The preparation outlasted its deadline: it is cancelled (its thread is interrupted, and the bounded git runner kills the tree of the git it waits on) and reads as expired from now on.
    private PrepareState expired(Running run) {
        return run.outcome()
                  .cancel(true)
               ? PrepareState.Failed.failed(UnitError.PrepareExpired.prepareExpired(run.id().value()))
               : finished(run);
    }

    private PrepareState finished(Running run) {
        return outcomeOf(run).fold(PrepareState.Failed::failed, _ -> PrepareState.Ready.ready());
    }

    private Result<Unit> outcomeOf(Running run) {
        return run.outcome()
                  .isCancelled()
               ? UnitError.PrepareExpired.prepareExpired(run.id().value()).result()
               : Result.lift(JobSources::failed,
                             (ThrowingFn0<Result<Unit>>)() -> run.outcome()
                                                                 .get())
                       .flatMap(outcome -> outcome);
    }

    private Result<Unit> prepared(TicketId id, Spec spec, Option<String> bundleSha256) {
        return mirrorOf(spec).map(mirror -> SourceWorkspace.sourceWorkspace(fetch,
                                                                            git,
                                                                            mirror,
                                                                            care,
                                                                            spec.repo()))
                       .flatMap(workspace -> sourced(workspace,
                                                     spec,
                                                     bundleSha256,
                                                     workspaces.resolve(id.value())))
                       .flatMap(_ -> tempMade(id));
    }

    /// The workspace at `path`, made and, for a `script` ticket, holding the file it runs (#550).
    private static Result<Unit> sourced(SourceWorkspace workspace, Spec spec, Option<String> bundleSha256, Path path) {
        return made(workspace, bundleSha256, spec.sha(), path).flatMap(_ -> scriptHeld(workspace, spec, path));
    }

    /// #550, the check that keeps the promise of a script ticket: only a regular file in the tree of the submitted sha is ever run. It is made here, before the preparation is ready, because no unit starts
    /// without a ready preparation; the workspace was just read back clean at that sha, so the file the unit opens is the one the commit holds. The other kinds name no file.
    private static Result<Unit> scriptHeld(SourceWorkspace workspace, Spec spec, Path path) {
        return spec.kind() == JobKind.SCRIPT
               ? Option.from(spec.args().stream().findFirst())
                       .toResult(SourceError.NotMade.notMade("script", "the spec names no file"))
                       .flatMap(file -> workspace.holdsScript(spec.sha(),
                                                              file,
                                                              path))
               : success(unit());
    }

    /// The job's own temp dir `<jobs>/<id>/tmp` (#471), made with the workspace and before the unit starts, so the first JVM finds it; the collector removes `<jobs>/<id>` with the workspace.
    private Result<Unit> tempMade(TicketId id) {
        return Result.lift(JobSources::failed,
                           (ThrowingFn0<Path>)() -> Files.createDirectories(jobs.resolve(id.value())
                                                                                .resolve(UnitArgv.JOB_TEMP)))
                     .map(_ -> unit());
    }

    /// A bundle source is made from the bundle; a source with none is the sha fetched into the mirror (`SourceWorkspace.fromSha`).
    private static Result<Unit> made(SourceWorkspace workspace, Option<String> bundleSha256, String head, Path path) {
        return workspace.discarded(path)
                        .flatMap(_ -> bundleSha256.map(bundle -> workspace.prepare(bundle, head, path))
                                                  .or(() -> workspace.fromSha(head, path)))
                        .map(_ -> unit());
    }

    /// The mirror of the spec's repo, which must lie under the mirrors' directory whatever the repo's text says.
    private Result<Path> mirrorOf(Spec spec) {
        var mirror = mirrors.resolve(spec.repo() + ".git").normalize();

        return mirror.startsWith(mirrors.normalize())
               ? success(mirror)
               : SourceError.NotMade.notMade("mirror",
                                             "the repo " + spec.repo() + " names a path outside the mirrors")
                                    .result();
    }

    private static Cause failed(Throwable thrown) {
        return SourceError.NotMade.notMade("prepare",
                                           Causes.fromThrowable(thrown).message());
    }
}
