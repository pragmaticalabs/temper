package org.pragmatica.temper.v2.cli.adapter;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// A CLI-local MIRROR of the part of temperd's `TicketServed` the CLI reads (G1, option B: the wire records move to
/// temper-protocol only after #203 merges, C-S5-G1): the ticket's `id` (always served; a body without it is not a ticket, so `{}`
/// reads as 32 and never as "no verdict yet", F4), the verdict the controller computed the record it stored and, for a re-book served in place of the asked ticket (#538), that ticket's id as `original`; and the `state`, of which only `UNREADABLE` (#556, a row the controller cannot decode) is acted on. Every other
/// served field is ignored on read (§5.1). The CLI never derives a verdict from the record (S5:55).
public record TicketServedRead(String id,
                               Option<Verdict> verdict,
                               Option<TicketRecord> record,
                               Option<String> original,
                               Option<String> state) {
    /// A constructor has no failure channel but an exception; the JSON read turns it into the typed failure the client reports as 32.
    public TicketServedRead(String id,
                            Option<Verdict> verdict,
                            Option<TicketRecord> record,
                            Option<String> original,
                            Option<String> state) {
        this.id = id;
        this.verdict = verdict;
        this.record = record;
        this.original = original;
        this.state = state;
        Components.nonNull(this);
    }
}
