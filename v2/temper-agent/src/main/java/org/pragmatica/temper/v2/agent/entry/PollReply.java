package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;


/// What a poll comes back with: the controller's answer, or `410` (design 3.2), the positive statement that this epoch is
/// retired. Every other status is a failure of the poll, not a reply.
public sealed interface PollReply {
    record Answered(AnswerBody body) implements PollReply {
        public Answered(AnswerBody body) {
            this.body = body;
            Components.nonNull(this);
        }
    }

    record Retired() implements PollReply {}

    static PollReply answered(AnswerBody body) {
        return new Answered(body);
    }

    static PollReply retired() {
        return new Retired();
    }
}
