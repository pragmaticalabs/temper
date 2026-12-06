package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.manifest.ManifestOutcome;
import org.pragmatica.temper.v2.agent.manifest.ManifestPlanner;
import org.pragmatica.temper.v2.agent.manifest.ManifestResults;
import org.pragmatica.temper.v2.agent.report.Tally;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// The findings of an ended run, read from the reports it left in its own workspace `<workspaces>/<id>` and the effective POM its unit wrote (`<out>/<id>`: the unit's step, never the agent's, C-S4H-GC-POM item 2): the counts and the summary from the
/// `<testcase>` elements (`ReportCounter.tally`, VR2, VR1) and the manifest result from the classes the spec's test goal was expected to report (`ManifestPlanner`, the effective POM
/// read by `ManifestCollector`) against the classes the reports name (`ReportedClasses`, VR3). A spec that reaches no test phase expects no class: its manifest is the
/// unspecified one. A manifest the rules cannot judge (`ManifestOutcome.Unsupported`) fails the read with its reason (`manifest: <reason>`), which the seal records as `unreadable: manifest: ...`
/// (C-SEAL-FINDINGS): the record is never a pass on a manifest nobody computed. A report that cannot be read fails the read too, never a zero.
public record ReportFindings(Path workspaces, Path out) implements FindingsSource {
    public static ReportFindings reportFindings(Path workspaces, Path out) {
        return new ReportFindings(workspaces, out);
    }

    @Override
    public Result<RecordFindings> findings(TicketId id, Option<Spec> spec) {
        var workspace = workspaces.resolve(id.value());

        return ReportCounter.tally(workspace).flatMap(tally -> manifest(id, spec, workspace).map(manifest -> found(tally,
                                                                                                                   manifest)));
    }

    private static RecordFindings found(Tally tally, ManifestResult manifest) {
        return RecordFindings.recordFindings(tally.counts(), manifest, tally.summary());
    }

    private Result<ManifestResult> manifest(TicketId id, Option<Spec> spec, Path workspace) {
        return spec.flatMap(known -> ManifestPlanner.plan(known, id))
                   .map(planned -> ManifestCollector.manifestCollector(out.resolve(id.value()))
                                                    .expected(workspace, planned)
                                                    .flatMap(outcome -> judged(outcome, workspace)))
                   .or(() -> Result.success(ManifestResult.unspecified()));
    }

    private static Result<ManifestResult> judged(ManifestOutcome outcome, Path workspace) {
        return switch (outcome) {
            case ManifestOutcome.Computed computed -> ReportedClasses.read(workspace).map(observed -> ManifestResults.manifestResult(computed.entries(),
                                                                                                                                     observed));
            case ManifestOutcome.Unsupported unsupported -> Causes.cause("manifest: " + unsupported.reason()).result();
        };
    }
}
