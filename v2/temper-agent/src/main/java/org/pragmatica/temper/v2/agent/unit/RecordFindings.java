package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.FindingsAbsent;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// What the run's reports say, beside what the unit says (`SealFacts`): the counts (VR2), the manifest result (VR3) and the summary
/// (VR1). It is the record assembly's input from S4's report tally and manifest results; the seal asks a `FindingsSource` for it. Findings
/// are `read` or `absent` (C-SEAL-FINDINGS): an absent one carries the empty counts, manifest and summary and the reason they are not the
/// run's (`FindingsAbsent`), so the record is sealed all the same and its verdict (`VerdictRules` rule 10) never reads the empty figures as
/// a run that counted zero.
public record RecordFindings(Counts counts, ManifestResult manifest, Summary summary, Option<FindingsAbsent> absence) {
    public RecordFindings(Counts counts, ManifestResult manifest, Summary summary, Option<FindingsAbsent> absence) {
        this.counts = counts;
        this.manifest = manifest;
        this.summary = summary;
        this.absence = absence;
        Components.nonNull(this);
    }

    /// The same findings whose summary says how many bytes of the archive's `reports.xml` the archive's bound cut.
    public RecordFindings withReportsCut(long bytes) {
        return new RecordFindings(counts, manifest, summary.withReportsCut(bytes), absence);
    }

    /// Findings the reports gave.
    public static RecordFindings recordFindings(Counts counts, ManifestResult manifest, Summary summary) {
        return new RecordFindings(counts, manifest, summary, none());
    }

    /// No findings, and why: the three figures are the empty ones.
    public static RecordFindings absent(FindingsAbsent reason) {
        return absent(reason, Summary.empty());
    }

    /// No findings, and why, with a summary that still names what could not be read (the `unreadable` rows): the counts stay the empty ones.
    public static RecordFindings absent(FindingsAbsent reason, Summary summary) {
        return new RecordFindings(Counts.none(), ManifestResult.unspecified(), summary, some(reason));
    }
}
