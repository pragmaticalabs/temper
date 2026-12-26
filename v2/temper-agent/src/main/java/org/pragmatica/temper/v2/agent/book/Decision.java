package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.memory.Bound;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;

import static org.pragmatica.lang.Option.some;


/// The agent's answer to one offer (AD3): accepted, with the record that goes into `accept.json` and the entry that is listed
/// under `accepted[]` in every poll, or refused, with the entry listed under `refused[]`.
public sealed interface Decision {
    record Accepted(AcceptRecord record, PollBody.Accepted listed) implements Decision {
        public Accepted(AcceptRecord record, PollBody.Accepted listed) {
            this.record = record;
            this.listed = listed;
            Components.nonNull(this);
        }

        public static Accepted accepted(AcceptRecord record) {
            return new Accepted(record,
                                PollBody.Accepted.accepted(record.id(), record.seq()));
        }
    }

    /// `bound` names what refused an `over-headroom` offer on an overbooked host; the wire says the reason alone.
    record Refused(RefusalReason reason, PollBody.Refused listed, Option<Bound> bound) implements Decision {
        public Refused(RefusalReason reason, PollBody.Refused listed, Option<Bound> bound) {
            this.reason = reason;
            this.listed = listed;
            this.bound = bound;
            Components.nonNull(this);
        }

        public static Refused refused(Offer offer, Refusal reason) {
            return refused(offer, reason.reason());
        }

        /// A refusal the host decides, not the admission rules: `disk-low` is in S1's table and in none of AD3's six.
        public static Refused refused(Offer offer, RefusalReason reason) {
            return new Refused(reason,
                               PollBody.Refused.refused(offer.id(), reason.text()),
                               Option.none());
        }

        public Refused withBound(Option<Bound> refusing) {
            return new Refused(reason, listed, refusing);
        }

        /// The reason as the agent's journal states it: `over-headroom`, or `over-headroom: percent of H`.
        public String why() {
            return reason.text() + bound.map(refusing -> ": " + refusing.text())
                                        .or("");
        }
    }

    static Decision accepted(Offer offer, long budget) {
        return Accepted.accepted(AcceptRecord.acceptRecord(offer.id(),
                                                           offer.seq(),
                                                           budget)
                                             .withSlot(offer.slot().filter(Boolean::booleanValue)));
    }

    /// G-h (IB1 idempotence, D458): the offer's id is already in the book. The same `(id, seq)` is a no-op, answered with the record
    /// the book holds (its stated `b` and slot mark, so neither is changed by what the offer says now); a different `seq`, or a grant that names none, is refused.
    static Decision reoffered(Offer offer, BookEntry held) {
        return held.acceptsOffer(offer.seq())
               ? Accepted.accepted(AcceptRecord.acceptRecord(offer.id(),
                                                             offer.seq(),
                                                             held.budget())
                                               .withSlot(some(held.slot()).filter(Boolean::booleanValue)))
               : refused(offer, Refusal.ID_IN_BOOK);
    }

    static Decision refused(Offer offer, Refusal reason) {
        return Refused.refused(offer, reason);
    }
}
