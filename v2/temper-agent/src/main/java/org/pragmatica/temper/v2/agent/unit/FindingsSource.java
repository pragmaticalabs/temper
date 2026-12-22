package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// SEAM: the findings of one ended run, read from the reports it left (S4's `Tally` for the counts and the summary, `ManifestResults` for the manifest; production:
/// `ReportFindings`). The spec of the ticket is given because the manifest is planned from it (`none` for a ticket whose accept states none). The seal reads them before it writes
/// the record; a source that cannot produce them fails, and the seal records that (C-SEAL-FINDINGS) as
/// `unreadable: <cause>`, and the record is sealed with absent findings, so a record never carries counts nobody counted and a seal never waits on the reports. A unit
/// that never ran (lost, never started) is not asked.
public interface FindingsSource {
    Result<RecordFindings> findings(TicketId id, Option<Spec> spec);

    /// The named cause the ended job's own files give for `exit`, for `TicketRecord.cause` (#330, #331): none for an exit the job's files say nothing about. Production: `job.sh`'s exit 7, with
    /// `<out>/toolchain-missing` naming the commands. The verdict never reads it.
    /// `spec` is the ticket's, as in `findings`: a job that never started its script says so (#550).
    default Option<String> cause(TicketId id, Option<Spec> spec, Exit exit) {
        return Option.none();
    }
}
