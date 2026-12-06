package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// SEAM (S4 handoff): the findings of one ended run, read from the reports it left (S4's `Tally` for the counts and the summary,
/// `ManifestResults` for the manifest). The seal reads them before it writes the record; a source that cannot produce them fails,
/// and the seal fails with it, so a record never carries counts nobody counted.
public interface FindingsSource {
    Result<RecordFindings> findings(TicketId id);

    /// The stand-in until S4's reports are wired: every read fails, so no record is sealed on made-up zeros.
    static FindingsSource unproduced() {
        return id -> UnitError.FindingsNotProduced.findingsNotProduced(id.value()).result();
    }
}
