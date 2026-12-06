package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// The body of `tickets/<id>/accept.json` (IB1 step 1): the offer's `(id, seq)`, the budget `b` the agent resolved at accept
/// (D774: for `--exclusive` the record states the resolved `b`) and the offer's spec. It carries no deadline: `Offer.deadline` is the
/// queue's expiry and feeds nothing the agent writes (C-S11-DEADLINE). The spec is what the start reads: `running[]` states ids only,
/// so the unit's kind, run deadline and Maven arguments can come from no other place than this file (MARKED GUESS, S-START: a spec
/// in `accept.json` rather than a second file; an `accept.json` without one, written before the start was wired, cannot be started and
/// fails the start naming it). MARKED GUESS (G-b): the design names the file, not its layout. The text form is `BookStores`'.
public record AcceptRecord(TicketId id, long seq, long b, Option<Spec> spec) {
    public AcceptRecord(TicketId id, long seq, long b, Option<Spec> spec) {
        this.id = id;
        this.seq = seq;
        this.b = b;
        this.spec = spec;
        Components.nonNull(this);
    }

    /// An accept with no spec: what the book reads back of a ticket whose `accept.json` states none.
    public static AcceptRecord acceptRecord(TicketId id, long seq, long b) {
        return new AcceptRecord(id, seq, b, Option.none());
    }

    public static AcceptRecord acceptRecord(TicketId id, long seq, long b, Spec spec) {
        return new AcceptRecord(id, seq, b, Option.some(spec));
    }

    /// The same accept stating the offer's spec.
    public AcceptRecord withSpec(Spec spec) {
        return acceptRecord(id, seq, b, spec);
    }

    /// STUB SEAM (red only): the sha256 of the source bundle the start prepares from; the red tree states no field for it.
    public AcceptRecord withSource(String source) {
        return this;
    }
}
