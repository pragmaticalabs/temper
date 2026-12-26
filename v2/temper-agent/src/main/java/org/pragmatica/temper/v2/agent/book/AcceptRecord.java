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
/// `source` is the sha256 of the source bundle the offer named: `running[]` states ids only, so the start (which prepares the workspace, C-SSTART-B2-SOURCE)
/// can read it from no other place than this file (MARKED GUESS: a field of `accept.json`; an `accept.json` without one, written before the start prepared
/// sources, cannot be prepared and fails the start naming it).
/// `slot` marks a job taken in the small slot (temper#624): it is not in the book that `H - book` subtracts. It is written only for such a job,
/// so every other `accept.json`, an older agent's among them, reads as an ordinary job.
public record AcceptRecord(TicketId id,
                           long seq,
                           long b,
                           Option<Spec> spec,
                           Option<String> source,
                           Option<Boolean> slot) {
    public AcceptRecord(TicketId id, long seq, long b, Option<Spec> spec, Option<String> source, Option<Boolean> slot) {
        this.id = id;
        this.seq = seq;
        this.b = b;
        this.spec = spec;
        this.source = source;
        this.slot = slot;
        Components.nonNull(this);
    }

    /// An accept with no spec: what the book reads back of a ticket whose `accept.json` states none.
    public static AcceptRecord acceptRecord(TicketId id, long seq, long b) {
        return new AcceptRecord(id, seq, b, Option.none(), Option.none(), Option.none());
    }

    /// The same accept stating the offer's spec.
    public AcceptRecord withSpec(Spec spec) {
        return new AcceptRecord(id, seq, b, Option.some(spec), source, slot);
    }

    /// The same accept stating the sha256 of the offer's source bundle.
    public AcceptRecord withSource(String bundleSha256) {
        return new AcceptRecord(id, seq, b, spec, Option.some(bundleSha256), slot);
    }

    /// The same accept with the small slot's mark, or without it.
    public AcceptRecord withSlot(Option<Boolean> mark) {
        return new AcceptRecord(id, seq, b, spec, source, mark);
    }
}
