package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.function.Consumer;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.io.FileOps;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.manifest.ManifestOutcome;
import org.pragmatica.temper.v2.agent.manifest.ManifestPlanner;
import org.pragmatica.temper.v2.agent.manifest.ManifestResults;
import org.pragmatica.temper.v2.agent.mutate.adapter.DiskRowSink;
import org.pragmatica.temper.v2.agent.report.LaunchMarker;
import org.pragmatica.temper.v2.agent.report.Tally;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;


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
    static final String CAUSE = TOOLCHAIN_MISSING;
    /// `job.sh`'s refusal (#360): its exit code and the file naming the reason (`repo-local-in-config`).
    static final int REFUSED_RC = 3;
    static final String REFUSED = "refused";
    /// `job.sh`'s bootstrap pre-step (#379): its exit code when `install -DskipTests -pl <modules> -am` failed (the main run never started), and the cause `TicketRecord.cause` carries.
    static final int BOOTSTRAP_RC = 8;
    static final String BOOTSTRAP_CAUSE = TicketCause.BOOTSTRAP.text();
    /// `job.sh`'s exit 9 (#404): every mvn exited 0 under `-fn`/`-fae` but its log reports a failure; `<out>/maven-reported-failure` says what, and that sentence is the cause.
    static final int MAVEN_REPORTED_FAILURE_RC = 9;
    static final String MAVEN_REPORTED_FAILURE = "maven-reported-failure";
    /// `job.sh`'s exit 6 (a run's mvn exited non-zero): the cause is the FAILURE modules the file names, none when the reactor log named none.
    static final int MAVEN_EXITED_RC = 6;
    /// #438: a mutate control that exited 16 (control-red) has no cause file; its `mutate.log` is scanned for a resolution failure (`UnresolvedArtifact`), none when it names none.
    static final String MUTATE_LOG = "mutate.log";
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
                                                                                         .resolve(ROWS)).map(block -> found(tally,
                                                                                                                            ManifestResult.unspecified()).withMutate(named(block,
                                                                                                                                                                           spec))))
               : ReportCounter.tally(roots, marker).flatMap(tally -> manifest(id, spec, workspace, roots, marker).map(manifest -> found(tally,
                                                                                                                                        manifest)));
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

        return new MutateBlock(kept);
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
    /// such file has no cause here. #406: exit 12 is a mutate unit's `REFUSED(preflight-undecided)`; the unit wrote its reason to the same file (`absent: <path>`, `not definitions: <parse message>`), and that line is the cause. #379: exit 8 is the bootstrap pre-step's failure, the cause `bootstrap`. #404: exit 9 is a build whose Maven exited 0 over a reported failure, the cause the sentence job.sh wrote. Exit 6 carries the FAILURE modules job.sh named, when it named any. #438: a build's exit 6/9 whose Maven log names an unresolved artifact leads that file with `deps-unresolved; <coordinate>; ...` (job.sh), and exit 16 reads the same sentence from `mutate.log`. No other exit has a cause here.
    @Override
    public Option<String> cause(TicketId id, Exit exit) {
        return exit instanceof Exit.Exited exited
               ? causeOf(out.resolve(id.value()),
                         exited.rc())
               : Option.none();
    }

    private static Option<String> causeOf(Path ticketOut, int rc) {
        return switch (rc) {
            case TOOLCHAIN_MISSING_RC -> Option.some(toolchainCause(ticketOut));
            case REFUSED_RC, MutateBlock.PREFLIGHT_REFUSED_RC -> refusedCause(ticketOut);
            case BOOTSTRAP_RC -> Option.some(BOOTSTRAP_CAUSE);
            case MAVEN_REPORTED_FAILURE_RC -> Option.some(mavenCause(ticketOut));
            case MAVEN_EXITED_RC -> namedModules(ticketOut);
            case MutateBlock.CONTROL_RED_RC -> unresolvedInMutateLog(ticketOut);
            default -> Option.none();
        };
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

    private static Option<String> unresolvedInMutateLog(Path ticketOut) {
        return FileOps.readBytes(ticketOut.resolve(MUTATE_LOG)).fold(_ -> Option.<String> none(),
                                                                     bytes -> UnresolvedArtifact.cause(new String(bytes,
                                                                                                                  StandardCharsets.UTF_8)));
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
