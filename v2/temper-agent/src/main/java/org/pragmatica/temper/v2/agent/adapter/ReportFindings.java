package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.io.FileOps;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.manifest.ManifestOutcome;
import org.pragmatica.temper.v2.agent.manifest.ManifestPlanner;
import org.pragmatica.temper.v2.agent.manifest.ManifestResults;
import org.pragmatica.temper.v2.agent.mutate.adapter.DiskRowSink;
import org.pragmatica.temper.v2.agent.mutate.adapter.HeapBoundBuild;
import org.pragmatica.temper.v2.agent.report.LaunchMarker;
import org.pragmatica.temper.v2.agent.report.Tally;
import org.pragmatica.temper.v2.agent.seam.MavenLog;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Counts.PluginCount;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;


/// The findings of an ended run, read from the reports it wrote and the effective POM its unit wrote (`<out>/<id>`: the unit's step, never the agent's, C-S4H-GC-POM item 2): the counts and the summary from the
/// `<testcase>` elements (`ReportCounter.tally`, VR2, VR1) and the manifest result from the classes the spec's test goal was expected to report (`ManifestPlanner`, the effective POM
/// read by `ManifestCollector`) against the classes the reports name (`ReportedClasses`, VR3). The run's reports are the files its unit wrote after its launch marker (`<out>/<id>/marker`, C-V213-R1 item 1):
/// those still in the workspace `<workspaces>/<id>` (the last run's) and those `job.sh` moved to `<out>/<id>/runs/<i>/reports` before the next run of a `--repeat` began (item 3), so a failure in ANY run is counted and the
/// last run overwrites none; the counts are the sum over the runs [guess: summed, not the last run's testcases; settle: CTO]. A marker that cannot be read fails the read (the seal records `unreadable`), never a count of every
/// file in sight. A spec that reaches no test phase expects no class: its manifest is the unspecified one. A manifest the rules cannot judge (`ManifestOutcome.Unsupported`) fails the read with its reason (`manifest: <reason>`), which the seal records as `unreadable: manifest: ...`
/// (C-SEAL-FINDINGS): the record is never a pass on a manifest nobody computed. A report that cannot be read fails the read too, never a zero.
public record ReportFindings(Path workspaces, Path out, Consumer<String> log) implements FindingsSource {
    static final String MARKER = "marker";
    /// `job.sh`'s toolchain preflight (#330): its exit code, the file naming the commands, and the cause `TicketRecord.cause` carries.
    static final int TOOLCHAIN_MISSING_RC = 7;
    static final String TOOLCHAIN_MISSING = "toolchain-missing";
    static final String SCRIPT_NOT_STARTED = "script-not-started";
    static final String CAUSE = TOOLCHAIN_MISSING;
    /// `job.sh`'s refusal (#360): its exit code and the file naming the reason (`repo-local-in-config`).
    static final int REFUSED_RC = 3;
    static final String REFUSED = "refused";
    /// The cause of an exit 12 whose reason file is absent, empty or unreadable (#462): such a record never carries a null cause.
    static final String NO_REASON_FILE = "preflight-undecided: the reason file is missing or empty";
    /// `job.sh`'s bootstrap pre-step (#379): its exit code when `install -DskipTests -pl <modules> -am` failed (the main run never started), and the cause `TicketRecord.cause` carries.
    static final int BOOTSTRAP_RC = 8;
    static final String BOOTSTRAP_CAUSE = TicketCause.BOOTSTRAP.text();
    /// `job.sh`'s exit 9 (#404): every mvn exited 0 under `-fn`/`-fae` but its log reports a failure; `<out>/maven-reported-failure` says what, and that sentence is the cause. A green `--tests` run with no testcase
    /// ends the same way.
    static final int MAVEN_REPORTED_FAILURE_RC = 9;
    static final String MAVEN_REPORTED_FAILURE = "maven-reported-failure";
    /// `job.sh`'s exit 6 (a run's mvn exited non-zero): the cause is the FAILURE modules the file names, none when the reactor log named none.
    static final int MAVEN_EXITED_RC = 6;
    /// #438: a mutate control that exited 16 (control-red) has no cause file; its `mutate.log` is read for a resolution failure, by the same reader as the build's logs.
    static final String MUTATE_LOG = "mutate.log";
    /// The most test or class names a red control's cause lists.
    static final int NAMED_LIMIT = 10;
    /// The mutate driver's INCOMPLETE (`ExitCodes`), and the file in which it names the mutants not checked for want of heap.
    static final int MUTATE_INCOMPLETE_RC = 15;
    static final String HEAP_BOUND = HeapBoundBuild.MARKER;
    /// `job.sh`'s watcher (#596): its exit code when it ended a job that hung, and the causes, without and with a test that may have run; the file `ArchiveParts.NO_OUTPUT` says that the exit is the watcher's.
    static final int NO_OUTPUT_RC = 10;
    static final String NO_OUTPUT_CAUSE = TicketCause.NO_OUTPUT.text();
    static final String HUNG_IN_TESTS_CAUSE = VerdictRules.HUNG_IN_TESTS;
    static final String RUNS = "runs";
    static final String ROWS = "rows";

    /// `log` takes the line the read says a row was dropped with (the agent's journal in production).
    public static ReportFindings reportFindings(Path workspaces, Path out, Consumer<String> log) {
        return new ReportFindings(workspaces, out, log);
    }

    @Override
    public Result<RecordFindings> findings(TicketId id, Option<Spec> spec) {
        var workspace = workspaces.resolve(id.value());
        var run = out.resolve(id.value());

        return marker(run).flatMap(marker -> read(id,
                                                  spec,
                                                  workspace,
                                                  List.of(workspace, run.resolve(RUNS)),
                                                  marker));
    }

    private Result<RecordFindings> read(TicketId id,
                                        Option<Spec> spec,
                                        Path workspace,
                                        List<Path> roots,
                                        LaunchMarker marker) {
        return isMutate(spec)
               ? ReportCounter.tally(roots, marker).flatMap(tally -> DiskRowSink.read(out.resolve(id.value())
                                                                                         .resolve(ROWS)).map(block -> controlled(found(tally,
                                                                                                                                       ManifestResult.unspecified()).withMutate(named(block,
                                                                                                                                                                                      spec)),
                                                                                                                                 id)))
               : ReportCounter.tally(roots, marker).flatMap(tally -> manifest(id, spec, workspace, roots, marker).map(manifest -> found(quoted(tally,
                                                                                                                                               out.resolve(id.value())),
                                                                                                                                        manifest)));
    }

    /// #497 (CTO ruling), #481: the control's own testcases and failing tests, which its reports no longer show (the reports are deleted once read, MU3), come from the file the driver sealed (rule: counts = the baseline pass's counts; mutant passes stay in the per-mutant rows); they are the record's counts and failures. Only a
    /// control writes the file (a green one has no failing tests), so its presence is the read. The failed testcases stay out of `failed`: rule 6 reads `failed > 0` before rule 7 and would turn `FAILED(control-red)` into `FAILED(tests)`; the failing tests are named in the summary.
    /// FER (degrade forward): a file that is missing or cannot be read leaves the findings as they were (no counts), logged, never another verdict.
    private RecordFindings controlled(RecordFindings findings, TicketId id) {
        return DiskRowSink.readControl(out.resolve(id.value()))
                          .onFailure(cause -> log.accept("mutate control: no evidence, the control file cannot be read: " + cause.message()))
                          .fold(_ -> findings,
                                found -> found.map(control -> withControl(findings,
                                                                          control,
                                                                          controlError(out.resolve(id.value()),
                                                                                       control)))
                                              .or(findings));
    }

    private static RecordFindings withControl(RecordFindings findings,
                                              DiskRowSink.ControlFile control,
                                              String firstError) {
        return findings.mutate()
                       .map(block -> RecordFindings.recordFindings(Counts.counts(PluginCount.pluginCount(control.testcases(),
                                                                                                         0,
                                                                                                         0),
                                                                                 PluginCount.pluginCount(0, 0, 0)),
                                                                   findings.manifest(),
                                                                   Summary.summary(control.failures(),
                                                                                   firstError))
                                                   .withMutate(block))
                       .or(findings);
    }

    /// A row for an id the spec does not name is no verdict of this ticket (C-V278-R1 item 4): it is dropped, and the log says which id and why. The spec's ids are the ticket's mutants.
    private MutateBlock named(MutateBlock block, Option<Spec> spec) {
        var ids = spec.map(Spec::mutantIds).or(List.of());
        var kept = block.rows()
                        .entrySet()
                        .stream()
                        .filter(row -> ids.contains(row.getKey()))
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

        block.rows()
             .keySet()
             .stream()
             .filter(id -> !ids.contains(id))
             .sorted()
             .forEach(id -> log.accept("mutate rows: dropped the row of " + id
                                      + ", an id that is not in the spec (" + String.join(", ", ids)
                                      + ")"));

        return new MutateBlock(kept,
                               block.killers()
                                    .map(all -> all.entrySet()
                                                   .stream()
                                                   .filter(row -> kept.containsKey(row.getKey()))
                                                   .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue))));
    }

    /// A mutate ticket's result is its driver's rows (C-MUTATE-WIRE-2, `<out>/<id>/rows`, MU1): its manifest is not planned, because the builds are the driver's and the unit runs no effective-POM step.
    private static boolean isMutate(Option<Spec> spec) {
        return spec.map(known -> known.kind() == JobKind.MUTATE)
                   .or(false);
    }

    /// The unit wrote the epoch as text before anything else of the run; none, or not a moment, is a failure.
    static Result<LaunchMarker> marker(Path run) {
        return FileOps.readBytes(run.resolve(MARKER))
                      .mapError(origin -> Causes.cause("reports: no run marker " + MARKER,
                                                       Option.some(origin)))
                      .flatMap(bytes -> HostText.number(MARKER,
                                                        new String(bytes, StandardCharsets.UTF_8).trim()))
                      .flatMap(LaunchMarker::launchMarker);
    }

    /// #330: `job.sh` exit 7 is its toolchain preflight; `<out>/<id>/toolchain-missing` names the commands, one per line. The cause is `toolchain-missing: <commands>`, or `toolchain-missing` when the file is
    /// unreadable (the exit alone already names it). #360: exit 3 is its refusal; `<out>/<id>/refused` names the reason, and that name is the cause (`repo-local-in-config`); a build that ended rc 3 and left no
    /// such file has no cause here. #406: exit 12 is a mutate unit's `REFUSED(preflight-undecided)`; the unit wrote its reason to the same file (`absent: <path>`, `not definitions: <parse message>`), and that line is the cause, or `NO_REASON_FILE` when there is none (#462). #379: exit 8 is the bootstrap pre-step's failure, the cause `bootstrap`. #404: exit 9 is a build whose Maven exited 0 over a reported failure, the cause the sentence job.sh wrote. Exit 6 carries the FAILURE modules job.sh named, when it named any. No other exit has a cause here.
    /// #550: a script that started owns its exit code, whatever job.sh means by the number: no cause is read when `<out>/<id>/script.log` is there (`job.sh` makes it only when it starts the script).
    /// A script ticket whose job ended non-zero without that file never started its script; when no other cause names the exit, `script-not-started` does. The controller reads a script's named cause so (`Rebooks`): with none, the
    /// exit is the script's own result. #596: the one exit of a started script that is not its own is the watcher's, exit 10 with `<out>/<id>/no-output` there.
    @Override
    public Option<String> cause(TicketId id, Option<Spec> spec, Exit exit) {
        return exit instanceof Exit.Exited exited
               ? causeOf(out.resolve(id.value()),
                         spec,
                         exited.rc())
               : Option.none();
    }

    private static Option<String> causeOf(Path ticketOut, Option<Spec> spec, int rc) {
        return rc == NO_OUTPUT_RC && ArchiveParts.endedWithoutOutput(ticketOut)
               ? Option.some(ArchiveParts.hungWithNoTest(ticketOut)
                             ? NO_OUTPUT_CAUSE
                             : HUNG_IN_TESTS_CAUSE)
               : ownCause(ticketOut, spec, rc);
    }

    private static Option<String> ownCause(Path ticketOut, Option<Spec> spec, int rc) {
        return ArchiveParts.scriptStarted(ticketOut)
               ? Option.none()
               : jobCause(ticketOut, rc).orElse(() -> notStarted(spec, rc));
    }

    private static Option<String> notStarted(Option<Spec> spec, int rc) {
        return spec.filter(known -> known.kind() == JobKind.SCRIPT && rc != 0)
                   .map(_ -> SCRIPT_NOT_STARTED);
    }

    private static Option<String> jobCause(Path ticketOut, int rc) {
        return switch (rc) {
            case TOOLCHAIN_MISSING_RC -> Option.some(toolchainCause(ticketOut));
            case REFUSED_RC -> refusedCause(ticketOut);
            case MutateBlock.PREFLIGHT_REFUSED_RC -> refusedCause(ticketOut).orElse(() -> Option.some(NO_REASON_FILE));
            case BOOTSTRAP_RC -> oomLed(List.of(ticketOut.resolve(ArchiveParts.BOOTSTRAP_LOG)),
                                        Option.some(BOOTSTRAP_CAUSE));
            case MAVEN_REPORTED_FAILURE_RC -> oomLed(buildLogs(ticketOut),
                                                     led(depsCause(buildReadings(ticketOut)),
                                                         Option.some(mavenCause(ticketOut))));
            case MAVEN_EXITED_RC -> oomLed(buildLogs(ticketOut),
                                           led(depsCause(buildReadings(ticketOut)), namedModules(ticketOut)));
            case MutateBlock.CONTROL_RED_RC -> oomLed(List.of(ticketOut.resolve(MUTATE_LOG)),
                                                      led(depsCause(mutateReadings(ticketOut)), controlLeg(ticketOut)));
            case MUTATE_INCOMPLETE_RC -> heapBoundCause(ticketOut);
            default -> Option.none();
        };
    }

    /// #457: which leg of a red control failed, as the record's cause: `control-failures` (testcases failed), `control-compile` or `control-not-built` (the build), `control-uncredited` (a green build whose expected
    /// classes ran no testcase), each with what it names or quotes. None without a readable control file. FER (degrade forward): the cause is a label, and no verdict or exit code reads it.
    private static Option<String> controlLeg(Path ticketOut) {
        return DiskRowSink.readControl(ticketOut)
                          .fold(_ -> Option.<DiskRowSink.ControlFile> none(),
                                found -> found)
                          .flatMap(control -> leg(ticketOut, control));
    }

    /// None for a control file of an older agent that names no failure: it does not say whether the control built.
    private static Option<String> leg(Path ticketOut, DiskRowSink.ControlFile control) {
        return control.failures()
                      .isEmpty()
               ? control.unbuilt()
                        .map(unbuilt -> unbuilt
                                        ? unbuiltLeg(ticketOut, control)
                                        : uncreditedLeg(control))
               : Option.some("control-failures; " + named(control.failures()));
    }

    private static String unbuiltLeg(Path ticketOut, DiskRowSink.ControlFile control) {
        return (compilerError(ticketOut).isPresent()
                ? "control-compile; "
                : "control-not-built; ") + controlError(ticketOut, control);
    }

    private static String uncreditedLeg(DiskRowSink.ControlFile control) {
        return control.unran()
                      .isEmpty()
               ? "control-uncredited; the definitions name no expected test"
               : "control-uncredited; no testcase ran in: " + named(control.unran());
    }

    /// The first error of a control that did not build: the compiler's, else Maven's failed goal; empty for a control that built.
    private static String controlError(Path ticketOut, DiskRowSink.ControlFile control) {
        return control.unbuilt()
                      .or(false) && control.failures()
                                           .isEmpty()
               ? compilerError(ticketOut).orElse(() -> failedGoal(ticketOut))
                              .or("the build log names no compiler error or failed goal")
               : "";
    }

    private static Option<String> compilerError(Path ticketOut) {
        return Option.from(mutateReadings(ticketOut).stream().flatMap(read -> read.compiler()
                                                                                  .stream()).findFirst());
    }

    private static Option<String> failedGoal(Path ticketOut) {
        return Option.from(mutateReadings(ticketOut).stream()
                                         .flatMap(read -> read.failure()
                                                              .stream())
                                         .map(MavenLog.Failure::text)
                                         .findFirst());
    }

    private static String named(List<String> names) {
        return names.size() > NAMED_LIMIT
               ? String.join(", ", names.subList(0, NAMED_LIMIT)) + " and " + (names.size() - NAMED_LIMIT) + " more"
               : String.join(", ", names);
    }

    /// #484 (CTO ruling): a build, its bootstrap pre-step (#577) or a control that exited non-zero (these four exits are the only ones that read a Maven log) and whose WHOLE log holds a JVM's own `OutOfMemoryError` message leads the cause with `oom-jvm`; what the other readers said follows.
    /// The verdict reads the leading reason (`VerdictRules` rule 4, `CauseTable`): `FAILED(oom)`, never `oom-own` unless the kernel's kill is recorded too. A log that cannot be read says nothing: FER (degrade forward), the guarantee being that the
    /// verdict, the cause class and the exit are what they were without this scan, the mechanism that `jvmOome` is a read that only adds a leading reason (`JvmOomCauseTest.anUnreadableLogLeavesTheCauseAsItWas` pins it).
    private static Option<String> oomLed(List<Path> logs, Option<String> rest) {
        return jvmOome(logs)
               ? Option.some(TicketCause.OOM_JVM.text()
                            + "; " + MavenLog.OOM_JVM_SERVED + rest.map(said -> "; " + said)
                                                                   .or(""))
               : rest;
    }

    private static boolean jvmOome(List<Path> logs) {
        return logs.stream()
                   .anyMatch(ReportFindings::holdsJvmOome);
    }

    private static boolean holdsJvmOome(Path log) {
        return HostAdapters.anyLineNoFollow(log, MavenLog.OOME_LINE_LIMIT, MavenLog::jvmOome, Causes::fromThrowable).or(false);
    }

    private static List<Path> buildLogs(Path ticketOut) {
        return ArchiveParts.runLogs(ticketOut).or(List.of());
    }

    /// #438 (C-438-1): a resolution failure in the log leads the cause (the row `deps-unresolved` matches the leading reason), what the script wrote follows.
    private static Option<String> led(Option<String> deps, Option<String> said) {
        return deps.map(lead -> said.map(rest -> lead + "; " + rest)
                                    .or(lead))
                   .orElse(() -> said);
    }

    private static Option<String> depsCause(List<MavenLog.Reading> readings) {
        return Option.from(readings.stream().flatMap(reading -> reading.depsCause()
                                                                       .stream()).findFirst());
    }

    /// The readings of the build's logs, run by run (`runs/<i>/mvn.log`, #460): the one reader of the Maven log. A log that cannot be read says nothing here: FER (degrade forward), the guarantee being that the verdict, the cause class and the exit are what they were without this read; the mechanism is that the read only adds a leading phrase or a summary quote, and `MavenLogReaderTest.noBuildLogMeansNothingQuotedAndNoDepsCause` pins it.
    private static List<MavenLog.Reading> buildReadings(Path ticketOut) {
        return ArchiveParts.runLogs(ticketOut).fold(_ -> List.<MavenLog.Reading> of(),
                                                    logs -> logs.stream()
                                                                .flatMap(log -> reading(log).stream())
                                                                .toList());
    }

    private static List<MavenLog.Reading> mutateReadings(Path ticketOut) {
        return reading(ticketOut.resolve(MUTATE_LOG)).stream()
                      .toList();
    }

    /// The end of a log (the archive's own bound, where a build says why it failed) through the reader; none when the log cannot be read.
    private static Option<MavenLog.Reading> reading(Path log) {
        return DiskArchiveStore.tailOf(log).fold(_ -> Option.<MavenLog.Reading> none(),
                                                 tail -> Option.some(MavenLog.read(new String(tail.last(),
                                                                                              StandardCharsets.UTF_8))));
    }

    /// #460: a build that failed before any test report names no failure of its own; the summary then quotes Maven's failed goal and the first compiler line, and names the failed module. Labels only: the verdict and exit are unchanged. A mutate ticket is not quoted: its `mutate.log` ends in the mutants' own red builds, so its last failed goal is not why the ticket is red.
    private static Tally quoted(Tally tally, Path ticketOut) {
        return tally.failures()
                    .isEmpty() && tally.firstError()
                                       .isEmpty()
               ? Option.from(buildReadings(ticketOut).stream()
                                          .filter(reading -> reading.failure()
                                                                    .isPresent())
                                          .findFirst())
                       .map(reading -> quoting(tally, reading))
                       .or(tally)
               : tally;
    }

    private static Tally quoting(Tally tally, MavenLog.Reading reading) {
        return Tally.tally(tally.counts(),
                           tally.failures(),
                           reading.firstError().or(""),
                           Stream.concat(tally.modules().stream(),
                                         reading.failedModule().stream()).toList(),
                           tally.details());
    }

    private static String toolchainCause(Path ticketOut) {
        return FileOps.readBytes(ticketOut.resolve(TOOLCHAIN_MISSING))
                      .map(bytes -> HostText.squeezed(new String(bytes, StandardCharsets.UTF_8)))
                      .fold(_ -> CAUSE,
                            names -> names.isEmpty()
                                     ? CAUSE
                                     : CAUSE + ": " + names);
    }

    private static String mavenCause(Path ticketOut) {
        return FileOps.readBytes(ticketOut.resolve(MAVEN_REPORTED_FAILURE))
                      .map(bytes -> HostText.squeezed(new String(bytes, StandardCharsets.UTF_8)))
                      .fold(_ -> MAVEN_REPORTED_FAILURE,
                            said -> said.isEmpty()
                                    ? MAVEN_REPORTED_FAILURE
                                    : said);
    }

    private static Option<String> namedModules(Path ticketOut) {
        return FileOps.readBytes(ticketOut.resolve(MAVEN_REPORTED_FAILURE))
                      .map(bytes -> HostText.squeezed(new String(bytes, StandardCharsets.UTF_8)))
                      .fold(_ -> Option.<String> none(),
                            said -> said.isEmpty()
                                    ? Option.<String> none()
                                    : Option.some(said));
    }

    /// temper#577: a mutate run booked below asked in which a mutant's JVM ran out of heap; the driver wrote those mutants' ids (`HeapBoundBuild`). The log cannot say it: a run at asked holds the same line under a RED that counts.
    private static Option<String> heapBoundCause(Path ticketOut) {
        return FileOps.readBytes(ticketOut.resolve(HEAP_BOUND))
                      .map(bytes -> HostText.squeezed(new String(bytes, StandardCharsets.UTF_8)))
                      .fold(_ -> Option.<String> none(),
                            ids -> Option.some(TicketCause.OOM_JVM.text()
                                              + "; " + MavenLog.OOM_JVM_SERVED
                                              + "; mutants: " + ids));
    }

    private static Option<String> refusedCause(Path ticketOut) {
        return FileOps.readBytes(ticketOut.resolve(REFUSED))
                      .map(bytes -> HostText.squeezed(new String(bytes, StandardCharsets.UTF_8)))
                      .fold(_ -> Option.<String> none(),
                            reason -> reason.isEmpty()
                                      ? Option.<String> none()
                                      : Option.some(reason));
    }

    private static RecordFindings found(Tally tally, ManifestResult manifest) {
        return RecordFindings.recordFindings(tally.counts(), manifest, tally.summary());
    }

    private Result<ManifestResult> manifest(TicketId id,
                                            Option<Spec> spec,
                                            Path workspace,
                                            List<Path> roots,
                                            LaunchMarker marker) {
        return spec.flatMap(known -> ManifestPlanner.plan(known, id))
                   .map(planned -> ManifestCollector.manifestCollector(out.resolve(id.value()))
                                                    .expected(workspace, planned)
                                                    .flatMap(outcome -> judged(outcome, roots, marker)))
                   .or(() -> Result.success(ManifestResult.unspecified()));
    }

    private static Result<ManifestResult> judged(ManifestOutcome outcome, List<Path> roots, LaunchMarker marker) {
        return switch (outcome) {
            case ManifestOutcome.Computed computed -> ReportedClasses.read(roots, marker).map(observed -> ManifestResults.manifestResult(computed.entries(),
                                                                                                                                         observed));
            case ManifestOutcome.Unsupported unsupported -> Causes.cause("manifest: " + unsupported.reason()).result();
        };
    }
}
