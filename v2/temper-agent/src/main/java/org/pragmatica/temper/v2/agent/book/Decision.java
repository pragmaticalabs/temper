package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.poll.PollBody;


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

    record Refused(Refusal reason, PollBody.Refused listed) implements Decision {
        public Refused(Refusal reason, PollBody.Refused listed) {
            this.reason = reason;
            this.listed = listed;
            Components.nonNull(this);
        }

        public static Refused refused(Offer offer, Refusal reason) {
            return new Refused(reason,
                               PollBody.Refused.refused(offer.id(), reason.text()));
        }
    }

    static Decision accepted(Offer offer, long budget) {
        return Accepted.accepted(AcceptRecord.acceptRecord(offer.id(), offer.seq(), budget));
    }

    static Decision refused(Offer offer, Refusal reason) {
        return Refused.refused(offer, reason);
    }
}
