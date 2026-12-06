package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// SEAM (S4 handoff): the findings of one ended run, read from the reports it left (S4's `Tally` for the counts and the summary,
/// `ManifestResults` for the manifest). The seal reads them before it writes the record; a source that cannot produce them fails, and
/// the seal records that (C-SEAL-FINDINGS): `FindingsNotProduced` is `not produced`, any other failure is `unreadable: <cause>`, and the
/// record is sealed with absent findings, so a record never carries counts nobody counted and a seal never waits on the reports. A unit
/// that never ran (lost, never started) is not asked.
public interface FindingsSource {
    Result<RecordFindings> findings(TicketId id);

    /// The stand-in until S4's reports are wired (the REQUIRED register row `FindingsSource.reports`): every read fails naming that it has
    /// none, so every ended unit seals `not produced` and the verdict is never a PASS.
    static FindingsSource unproduced() {
        return id -> UnitError.FindingsNotProduced.findingsNotProduced(id.value()).result();
    }
}
