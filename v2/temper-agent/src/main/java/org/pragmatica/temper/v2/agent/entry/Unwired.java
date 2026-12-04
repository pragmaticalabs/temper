package org.pragmatica.temper.v2.agent.entry;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The seams as they stand until the job book (WP3), the window (WP2) and the drift guard (WP6) merge: an agent that polls,
/// reports `H=0` and nothing else, so no offer is made to it, and refuses to accept or start anything it is handed. It proves the
/// entry point (the address, the key, the loop, the retries, the fault points) and nothing more.
public sealed interface Unwired {
    String AGENT_VERSION = "v2-s2wp7";
    String TERMS = "unwired";

    static PollSource source() {
        return epoch -> success(idle(epoch));
    }

    static JobBook book() {
        return new NoBook();
    }

    static AnswerExtras extras() {
        return answer -> success(unit());
    }

    private static PollBody idle(long epoch) {
        return new PollBody(epoch,
                            AGENT_VERSION,
                            TERMS,
                            0,
                            0,
                            0,
                            0,
                            0,
                            PollBody.Partitions.partitions(0, 0, 0),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of());
    }

    record NoBook() implements JobBook, Unwired {
        @Override
        public Result<Unit> accept(Offer offer) {
            return AgentError.Unwired.unwired("job book (accept)").result();
        }

        @Override
        public Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq) {
            return success(Option.none());
        }

        @Override
        public Result<Unit> start(TicketId id) {
            return AgentError.Unwired.unwired("job book (start)").result();
        }

        @Override
        public Result<Unit> revoke(TicketId id) {
            return success(unit());
        }

        @Override
        public Result<Unit> discardOlderThan(long epoch) {
            return success(unit());
        }

        @Override
        public Result<Unit> retire() {
            return success(unit());
        }
    }
}
