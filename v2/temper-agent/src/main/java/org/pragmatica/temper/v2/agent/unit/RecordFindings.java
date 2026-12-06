package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;


/// What the run's reports say, beside what the unit says (`SealFacts`): the counts (VR2), the manifest result (VR3) and the summary
/// (VR1). It is the record assembly's input from S4's report tally and manifest results; the seal asks a `FindingsSource` for it and
/// never makes up a value when the source has none.
public record RecordFindings(Counts counts, ManifestResult manifest, Summary summary) {
    public RecordFindings(Counts counts, ManifestResult manifest, Summary summary) {
        this.counts = counts;
        this.manifest = manifest;
        this.summary = summary;
        Components.nonNull(this);
    }

    public static RecordFindings recordFindings(Counts counts, ManifestResult manifest, Summary summary) {
        return new RecordFindings(counts, manifest, summary);
    }
}
