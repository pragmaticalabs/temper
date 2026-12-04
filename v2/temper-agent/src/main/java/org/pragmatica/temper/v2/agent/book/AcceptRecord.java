package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The body of `tickets/<id>/accept.json` (IB1 step 1): the offer's `(id, seq)` and the budget `b` the agent resolved at accept
/// (D774: for `--exclusive` the record states the resolved `b`). It carries no deadline: `Offer.deadline` is the queue's expiry
/// and feeds nothing the agent writes (C-S11-DEADLINE). MARKED GUESS (G-b): the design names the file, not its layout. The text
/// form is `BookStores`'; the writer (WP5) creates the file, this record is only its content.
public record AcceptRecord(TicketId id, long seq, long b) {
    public AcceptRecord(TicketId id, long seq, long b) {
        this.id = id;
        this.seq = seq;
        this.b = b;
        Components.nonNull(this);
    }

    public static AcceptRecord acceptRecord(TicketId id, long seq, long b) {
        return new AcceptRecord(id, seq, b);
    }
}
