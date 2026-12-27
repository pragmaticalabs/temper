package org.pragmatica.temper.v2.agent.unit;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.agent.manifest.ManifestPlanner;
import org.pragmatica.temper.v2.agent.manifest.ManifestSpec;
import org.pragmatica.temper.v2.agent.seam.EventsCopy;
import org.pragmatica.temper.v2.agent.source.MavenArgs;
import org.pragmatica.temper.v2.agent.source.SeedTails;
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
/// - `TMPDIR` at the job's own temp dir `<state>/jobs/<id>/tmp` in every unit that has a layout (#471, C-471-1): concurrent jobs on one host never share a temp dir, it lies outside the workspace
///   (no walker over the tree meets it) and the disk guard measures it (`WriteRoots`). No unit carries `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS` or `_JAVA_OPTIONS` (#496, C-T496): a JVM prints "Picked up <variable>: ..." on stderr for each, which breaks product tests that read a forked JVM's merged output;
///   JVM temp files therefore go to the shared `/tmp` again (accepted cost). `HOME` and `user.home` are not touched;
/// - `JAVA_HOME` and `PATH` from the one toolchain definition (`Toolchain`, #330) in every unit: the Maven and the JDK the provisioner installed, never whatever the user manager's PATH holds;
/// - no `--slice` and no `Slice=`: the unit lands where the user manager is, `temper.slice` (placement is `setup-builder`'s).
///
/// MARKED GUESSES: a budget of whole GiB is written `<n>G` as the design does, any other in exact bytes; `RuntimeMaxSec` is the
/// spec's run deadline in whole seconds; `MAVEN_ARGS` carries the spec's Maven arguments for every kind (the design shows no
/// other channel to `job.sh`).
public record UnitArgv(String uid, String jobScript, Option<Layout> layout, List<String> toolchain) {
    /// The stop bound every job unit is started with (`TimeoutStopSec=`); the seal's hang guard is three times it (`UnitSettle`), and is also the bound it assumes for a unit that reports none.
    public static final int STOP_TIMEOUT_SECONDS = 30;
    /// The directory under the agent's state dir that holds one job's own directories, `<state>/jobs/<id>` (#471); its `tmp` is the job's temp dir. `JobSources` creates it before the unit starts and the collector removes it with the ticket's workspace.
    public static final String JOBS = "jobs";
    public static final String JOB_TEMP = "tmp";
    /// The memory the mutate driver itself needs inside the unit (`D` of the cgroup tree, MU1): the driver's JVM and its stdin-held builds' launch. MARKED GUESS: 512 MiB; a measurement on a host settles it.
    public static final long MUTATE_DRIVER_NEED = 512L<< 20;
    private static final long GIB = 1L<< 30;
    private static final String PROGRAM = "systemd-run";

    /// The properties that make Maven run no test.
    private static final List<String> SKIP_TESTS = List.of("skipTests", "maven.test.skip", "maven.test.skip.exec");

    /// The file under `<out>/<id>` that holds the job unit's own `memory.events`, copied by the unit's `ExecStopPost` (#354).
    public static final String OWN_EVENTS = "own-memory.events";
    /// The files beside it that hold the job unit's own `memory.peak` and `memory.stat` at its end (#470), copied by the same stop step.
    public static final String OWN_PEAK = "own-memory.peak";
    public static final String OWN_STAT = "own-memory.stat";

    /// Every way in is checked by the type itself, as `TicketId`'s is: the canonical constructor refuses what `unitArgv` refuses,
    /// so no vector exists with an empty uid (`DOCKER_HOST=unix:///run/user//docker.sock`) or a script that is not a normalised
    /// absolute path. A constructor has no failure channel but an exception.
    public UnitArgv(String uid, String jobScript, Option<Layout> layout, List<String> toolchain) {
        var checked = checked(uid, jobScript).unwrap();

        this.uid = checked.uid();
        this.jobScript = checked.jobScript();
        this.layout = layout;
        this.toolchain = toolchain;
        Components.nonNull(this);
    }

    /// The argv builder of uid `<T>` (digits) and the absolute, normalised path of `job.sh`.
    public static Result<UnitArgv> unitArgv(String uid, String jobScript) {
        return checked(uid, jobScript).map(checked -> new UnitArgv(checked.uid(),
                                                                   checked.jobScript(),
                                                                   Option.none(),
                                                                   List.of()));
    }

    /// Where the unit of a ticket works on the host: `<workspaces>/<id>` is its workspace (`WorkingDirectory=`), the one the workspace maker made before the unit starts
    /// (`JobSources`), so a job never runs in a directory nothing prepared; `<mirrors>/<repo>.git` is its repository's mirror; `<out>/<id>` is where `job.sh` writes its facts,
    /// outside the workspace (a file in the tree would be a change of it).
    public record Layout(String workspaces, String mirrors, String out, String jobs, Option<String> jobCgroups) {
        public Layout(String workspaces, String mirrors, String out, String jobs, Option<String> jobCgroups) {
            this.workspaces = workspaces;
            this.mirrors = mirrors;
            this.out = out;
            this.jobs = jobs;
            this.jobCgroups = jobCgroups;
            Components.nonNull(this);
        }

        /// `jobs` is the directory of the jobs' own directories, `<jobs>/<id>/tmp` being a job's temp dir (#471): the agent creates it (`JobSources`) and collects it (`GcWorker`).
        public static Layout layout(String workspaces, String mirrors, String out, String jobs) {
            return new Layout(workspaces, mirrors, out, jobs, Option.none());
        }

        /// The same layout whose units capture their own `memory.events` at the end of their run (#354): `holder` is the cgroup name that holds the job units (`AgentCgroup.parent`).
        public Layout capturingWindowIn(String holder) {
            return new Layout(workspaces, mirrors, out, jobs, Option.some(holder));
        }
    }

    /// The same vector whose units start in the workspace of their ticket and run `job.sh --phase run` there (see `Layout`).
    public UnitArgv withLayout(Layout layout) {
        return new UnitArgv(uid, jobScript, Option.some(layout), toolchain);
    }

    /// The same vector whose units carry the toolchain's `JAVA_HOME` and `PATH` assignments (`Toolchain`): the one definition the provisioner installs from.
    public UnitArgv withToolchain(List<String> assignments) {
        return new UnitArgv(uid, jobScript, layout, List.copyOf(assignments));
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

    /// The `systemd-run` vector of the unit of ticket `id` with the budget `budget` the book holds, the spec and the source bundle `accept.json` holds (none: a sha source):
    /// what the start has after an `accept.json` is written, when the offer is no longer in hand.
    public Result<List<String>> start(TicketId id, long budget, Spec spec, Option<String> bundle) {
        return Result.all(Verify.ensure(budget, Verify.Is::positive, UnitError.NoBudget::noBudget),
                          spec.runDeadlineSeconds().toResult(UnitError.NoRunDeadline.noRunDeadline(id.text())))
                     .map((bytes, seconds) -> argv(id, spec, bundle, bytes, seconds));
    }

    private List<String> argv(TicketId id, Spec spec, Option<String> bundle, long budget, int seconds) {
        return Stream.of(manager().command(PROGRAM,
                                           List.of("--unit=" + UnitStatus.unitName(id.text()))).stream(),
                         Stream.of(properties(spec.kind(),
                                              budget,
                                              seconds),
                                   workingDirectory(id),
                                   windowCapture(id))
                               .flatMap(part -> part)
                               .flatMap(UnitArgv::property),
                         environment(id, spec).map(UnitArgv::setenv),
                         Stream.of(jobScript),
                         runPhase(id, spec, bundle, budget))
                     .flatMap(parts -> parts)
                     .toList();
    }

    /// The arguments of `job.sh --phase run` (the agent prepared the workspace in Java, so `job.sh` runs only the run phase: the Maven runs, the final status), when the
    /// vector knows the layout: the ticket's workspace, out directory, head and mirror; the forced Maven repository (`MavenArgs`); `--bundle` only for a bundle source (a sha source has none); the repeat count; the effective-POM step (`--pom-arg`, one token each: the planner's step, whose program `mvn` is the unit's own, run by `job.sh` in the unit so the
    /// agent never runs the build tool; none when the spec reaches no test phase); `--script` for a `script` ticket (#550); and, after `--`, the Maven arguments of the spec, or the path and arguments of its script (`command`). A job has no gate (CTO 2026-12-12): it runs exactly the goals its spec names.
    private Stream<String> runPhase(TicketId id, Spec spec, Option<String> bundle, long budget) {
        return layout.stream()
                     .flatMap(where -> Stream.of(Stream.of("--phase", "run"),
                                                 Stream.of("--ws",
                                                           where.workspaces() + "/" + id.text()),
                                                 Stream.of("--out",
                                                           where.out() + "/" + id.text()),
                                                 Stream.of("--sha",
                                                           spec.sha()),
                                                 Stream.of("--mirror",
                                                           where.mirrors() + "/" + spec.repo() + ".git"),
                                                 Stream.of("--maven-args",
                                                           MavenArgs.forWorkspace(where.workspaces() + "/" + id.text(),
                                                                                  SeedTails.forRepo(spec.repo()))),
                                                 bundle.stream().flatMap(sha256 -> Stream.of("--bundle", sha256)),
                                                 Stream.of("--runs",
                                                           Integer.toString(spec.repeat())),
                                                 pomStep(id,
                                                         spec,
                                                         where.workspaces() + "/" + id.text()),
                                                 mutateStep(spec, budget),
                                                 bootstrapStep(spec),
                                                 scriptStep(spec.kind()),
                                                 requireTestcasesStep(id, spec),
                                                 Stream.of("--"),
                                                 command(spec))
                                             .flatMap(part -> part));
    }

    /// A `mutate` job's flags (C-MUTATE-WIRE): the unit's budget `b` and the driver's need `D`, which `job.sh` writes into the job file and hands over to `temper-agent mutate`; no other kind carries them, so
    /// `job.sh` runs `mvn` itself for every other kind. The wire kind is the only switch: nothing else in a spec says a ticket is a mutate.
    private static Stream<String> mutateStep(Spec spec, long budget) {
        return spec.kind() == JobKind.MUTATE
               ? Stream.concat(Stream.of("--mutate-budget",
                                         Long.toString(budget),
                                         "--mutate-need",
                                         Long.toString(MUTATE_DRIVER_NEED)),
                               underStep(spec, budget))
               : Stream.empty();
    }

    /// `--mutate-under` (temper#577): the unit is booked below what the lane asked, so the driver does not count a mutant whose JVM ran out of heap (`HeapBoundBuild`).
    private static Stream<String> underStep(Spec spec, long budget) {
        return budget < spec.asked()
               ? Stream.of("--mutate-under")
               : Stream.empty();
    }

    /// #550: `--script` tells `job.sh` that the words after `--` are a file of the workspace and its argv, to be run once, and not Maven's. The kind is the only switch.
    private static Stream<String> scriptStep(JobKind kind) {
        return kind == JobKind.SCRIPT
               ? Stream.of("--script")
               : Stream.empty();
    }

    /// `--require-testcases`: the ticket has `--tests` and its Maven phase runs tests (not skipped by an argument), so `job.sh` fails a green run that reports none.
    private static Stream<String> requireTestcasesStep(TicketId id, Spec spec) {
        return spec.kind() != JobKind.MUTATE && !spec.tests()
                                                     .isEmpty() && ManifestPlanner.plan(spec, id)
                                                                                  .map(UnitArgv::runsTests)
                                                                                  .or(false)
               ? Stream.of("--require-testcases")
               : Stream.empty();
    }

    private static boolean runsTests(ManifestSpec planned) {
        return SKIP_TESTS.stream().noneMatch(name -> "true".equalsIgnoreCase(planned.userProperties().get(name)));
    }

    /// The words after `--`. A script's reach it unchanged, so each is written `literal`; Maven's are passed as they always were (systemd replaces a `$NAME` in them: not changed by #550).
    private static Stream<String> command(Spec spec) {
        return spec.kind() == JobKind.SCRIPT
               ? spec.args()
                     .stream()
                     .map(UnitArgv::literal)
               : spec.mavenArguments()
                     .stream();
    }

    /// `word` as systemd hands it to the process unchanged: systemd replaces `$NAME` and `${NAME}` in a unit's command and turns `$$` into `$`; it leaves `$(x)`, `;`, `*`, `%n` and quotes as they are (observed on systemd 255).
    private static String literal(String word) {
        return word.replace("$", "$$");
    }

    /// #379: `--bootstrap <modules>` (comma-joined, the spec's validated list) when the spec has one; the pre-step's argv is `job.sh`'s alone, so the flag carries nothing but the modules.
    private static Stream<String> bootstrapStep(Spec spec) {
        return spec.bootstrap()
                   .stream()
                   .flatMap(modules -> Stream.of("--bootstrap",
                                                 String.join(",", modules)));
    }

    /// The effective-POM step as `--pom-arg <token>` pairs, `${ws}` replaced by the ticket's workspace; the program, `mvn`, is the unit's own call (`job.sh`).
    private static Stream<String> pomStep(TicketId id, Spec spec, String workspace) {
        return ManifestPlanner.plan(spec, id)
                              .stream()
                              .flatMap(planned -> planned.pomArgs()
                                                         .stream())
                              .flatMap(token -> Stream.of("--pom-arg",
                                                          token.replace(ManifestPlanner.WORKSPACE, workspace)));
    }

    private static Stream<String> properties(JobKind kind, long budget, int seconds) {
        return Stream.concat(Stream.of("MemoryMax=" + memory(budget),
                                       "MemorySwapMax=0",
                                       "OOMScoreAdjust=-800",
                                       "RuntimeMaxSec=" + seconds,
                                       "KillMode=control-group",
                                       "TimeoutStopSec=" + STOP_TIMEOUT_SECONDS,
                                       "RemainAfterExit=yes",
                                       "CollectMode=inactive"),
                             delegation(kind));
    }

    /// #354, why the window is captured by the unit and not read by the agent at seal: systemd removes the unit's cgroup (and its `memory.events`) when the unit leaves `running`, a
    /// failed or exited one included (`RemainAfterExit=yes` and `CollectMode=inactive` keep the unit loaded, not its cgroup), so a read at seal always lost the race. `ExecStopPost` runs after the main process
    /// is gone and while the cgroup still exists, also after an OOM kill, so the copy holds the final counters. The `-` prefix makes a failed copy invisible to the unit's result (a job that exited 0 stays exit 0);
    /// a copy that did not happen leaves no file, which the seal reads as before (the window is `unreadable`, never zero). A path systemd would parse (`EventsCopy.PLAIN_PATH`) is not captured: systemd would parse it, not pass it.
    private Stream<String> windowCapture(TicketId id) {
        return Stream.of(captured(id, EventsCopy::events, OWN_EVENTS),
                         captured(id, EventsCopy::peak, OWN_PEAK),
                         captured(id, EventsCopy::stat, OWN_STAT)).flatMap(Option::stream);
    }

    /// One `ExecStopPost` line, made by `copy`, copying one of the cgroup's files to `<out>/<id>/<name>`, or none for a layout that captures nothing or a path systemd would parse. Each line is its own step: a failed copy of one leaves the others.
    private Option<String> captured(TicketId id, Fn2<Option<String>, String, String> copy, String name) {
        return layout.flatMap(where -> where.jobCgroups()
                                            .flatMap(holder -> copy.apply(holder
                                                                         + "/" + UnitStatus.unitName(id.text())
                                                                         + ".service",
                                                                          where.out() + "/" + id.text() + "/" + name)))
                     .map(command -> "ExecStopPost=" + command);
    }

    private Stream<String> workingDirectory(TicketId id) {
        return layout.stream()
                     .map(where -> "WorkingDirectory=" + where.workspaces() + "/" + id.text());
    }

    private static Stream<String> delegation(JobKind kind) {
        return kind == JobKind.MUTATE
               ? Stream.of("Delegate=yes")
               : Stream.empty();
    }

    private Stream<String> environment(TicketId id, Spec spec) {
        return Stream.of(Stream.of("MAVEN_ARGS=" + String.join(" ",
                                                               spec.mavenArguments()),
                                   "TEMPER_TICKET=" + id.text(),
                                   "DOCKER_HOST=unix:///run/user/" + uid + "/docker.sock"),
                         layout.stream()
                               .flatMap(where -> jobEnvironment(where.jobs() + "/" + id.text() + "/" + JOB_TEMP).stream()),
                         toolchain.stream())
                     .flatMap(part -> part);
    }

    /// The per-job temp dir's environment (#471) for the temp dir `temp`: `TMPDIR` only (C-T496). No JVM option variable (`JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS`) is carried: every JVM prints a "Picked up ..." notice line on stderr when one is set, which breaks product tests reading a forked JVM's merged output.
    public static List<String> jobEnvironment(String temp) {
        return List.of("TMPDIR=" + temp);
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
