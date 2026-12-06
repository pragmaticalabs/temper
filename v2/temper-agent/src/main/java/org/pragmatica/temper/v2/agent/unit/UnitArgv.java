package org.pragmatica.temper.v2.agent.unit;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// The `systemd-run` argument vector of a job unit (design AD5, IB1 step 4), the one place it is written. It is an argument
/// vector, never a shell line: Maven's arguments travel as the value of one `--setenv=MAVEN_ARGS=` token, so text in them that
/// looks like an option is inert.
///
/// What it fixes, each a confinement line a test pins:
/// - `MemoryMax=<b>` and `MemorySwapMax=0`: the kernel caps the job at its budget, with no swap to hide behind;
/// - `Delegate=yes` for a `mutate` job only (MU1): no other unit is handed a subtree to manage;
/// - `DOCKER_HOST` at uid `temper`'s rootless socket in every unit: no job reaches the system daemon (IP);
/// - `TMPDIR` at `JOB_TEMP` in every unit: the temp dir the job writes to is the one the disk guard measures (`WriteRoots`), never whatever
///   the user manager's environment holds (C-V229-R1);
/// - no `--slice` and no `Slice=`: the unit lands where the user manager is, `temper.slice` (placement is `seed-host`'s).
///
/// MARKED GUESSES: a budget of whole GiB is written `<n>G` as the design does, any other in exact bytes; `RuntimeMaxSec` is the
/// spec's run deadline in whole seconds; `MAVEN_ARGS` carries the spec's Maven arguments for every kind (the design shows no
/// other channel to `job.sh`).
public record UnitArgv(String uid, String jobScript, Option<String> workspaces) {
    /// The job's temp dir, the unit's `TMPDIR`. `WriteRoots.JOB_TEMP` is this value: one constant, two readers (the unit's argv and the
    /// disk guard's roots). It is defined here because the unit layer sits below the adapters, which are the only importers of it.
    public static final String JOB_TEMP = "/tmp";
    private static final long GIB = 1L<< 30;
    private static final String PROGRAM = "systemd-run";

    /// Every way in is checked by the type itself, as `TicketId`'s is: the canonical constructor refuses what `unitArgv` refuses,
    /// so no vector exists with an empty uid (`DOCKER_HOST=unix:///run/user//docker.sock`) or a script that is not a normalised
    /// absolute path. A constructor has no failure channel but an exception.
    public UnitArgv(String uid, String jobScript, Option<String> workspaces) {
        var checked = checked(uid, jobScript).unwrap();

        this.uid = checked.uid();
        this.jobScript = checked.jobScript();
        this.workspaces = workspaces;
        Components.nonNull(this);
    }

    /// The argv builder of uid `<T>` (digits) and the absolute, normalised path of `job.sh`.
    public static Result<UnitArgv> unitArgv(String uid, String jobScript) {
        return checked(uid, jobScript).map(checked -> new UnitArgv(checked.uid(), checked.jobScript(), Option.none()));
    }

    /// The same vector whose units start in the workspace of their ticket, `<root>/<id>` (`WorkingDirectory=`): the one the workspace maker made
    /// before the offer was accepted (`JobSources`), so a job never runs in a directory nothing prepared.
    public UnitArgv withWorkspaces(String root) {
        return new UnitArgv(uid, jobScript, Option.some(root));
    }

    private static Result<Checked> checked(String uid, String jobScript) {
        return Verify.ensure(uid, UnitManager::isUid, UnitError.NotAUid::notAUid).flatMap(valid -> withScript(valid,
                                                                                                              jobScript));
    }

    private static Result<Checked> withScript(String uid, String jobScript) {
        return Verify.ensure(jobScript, UnitArgv::isNormalisedAbsolute, UnitError.NotAJobScript::notAJobScript).map(script -> new Checked(uid,
                                                                                                                                          script));
    }

    private record Checked(String uid, String jobScript) {}

    /// The user manager this vector starts the unit under: the one of its uid.
    public UnitManager manager() {
        return new UnitManager(uid);
    }

    /// The `systemd-run` vector of the unit of ticket `id` with the budget `budget` the book holds and the spec `accept.json` holds:
    /// what the start has after an `accept.json` is written, when the offer is no longer in hand.
    public Result<List<String>> start(TicketId id, long budget, Spec spec) {
        return Result.all(Verify.ensure(budget, Verify.Is::positive, UnitError.NoBudget::noBudget),
                          spec.runDeadlineSeconds().toResult(UnitError.NoRunDeadline.noRunDeadline(id.text())))
                     .map((bytes, seconds) -> argv(id, spec, bytes, seconds));
    }

    private List<String> argv(TicketId id, Spec spec, long budget, int seconds) {
        return Stream.of(manager().command(PROGRAM,
                                           List.of("--unit=" + UnitStatus.unitName(id.text()))).stream(),
                         Stream.concat(properties(spec.kind(),
                                                  budget,
                                                  seconds),
                                       workingDirectory(id))
                               .flatMap(UnitArgv::property),
                         environment(id, spec).map(UnitArgv::setenv),
                         Stream.of(jobScript))
                     .flatMap(parts -> parts)
                     .toList();
    }

    private static Stream<String> properties(JobKind kind, long budget, int seconds) {
        return Stream.concat(Stream.of("MemoryMax=" + memory(budget),
                                       "MemorySwapMax=0",
                                       "OOMScoreAdjust=-800",
                                       "RuntimeMaxSec=" + seconds,
                                       "KillMode=control-group",
                                       "TimeoutStopSec=30",
                                       "RemainAfterExit=yes",
                                       "CollectMode=inactive"),
                             delegation(kind));
    }

    private Stream<String> workingDirectory(TicketId id) {
        return workspaces.stream()
                         .map(root -> "WorkingDirectory=" + root + "/" + id.text());
    }

    private static Stream<String> delegation(JobKind kind) {
        return kind == JobKind.MUTATE
               ? Stream.of("Delegate=yes")
               : Stream.empty();
    }

    private Stream<String> environment(TicketId id, Spec spec) {
        return Stream.of("MAVEN_ARGS=" + String.join(" ", spec.mavenArguments()),
                         "TEMPER_TICKET=" + id.text(),
                         "DOCKER_HOST=unix:///run/user/" + uid + "/docker.sock",
                         "TMPDIR=" + JOB_TEMP);
    }

    private static Stream<String> property(String property) {
        return Stream.of("-p", property);
    }

    private static String setenv(String variable) {
        return "--setenv=" + variable;
    }

    private static String memory(long budget) {
        return budget % GIB == 0
               ? budget / GIB + "G"
               : Long.toString(budget);
    }

    /// Absolute and equal to its own normal form: no `..` or `.` segment, no `//`, no trailing `/` (`/a/../../x` names `/x`).
    private static boolean isNormalisedAbsolute(String path) {
        return path.startsWith("/")
               && !path.endsWith("/")
               && !path.contains("//")
               && !hasDotSegment(path);
    }

    /// A segment that is `.` or `..`: in the middle (`/./`, `/../`) or last (`/.`, `/..`).
    private static boolean hasDotSegment(String path) {
        return path.contains("/./") || path.contains("/../") || path.endsWith("/.") || path.endsWith("/..");
    }
}
