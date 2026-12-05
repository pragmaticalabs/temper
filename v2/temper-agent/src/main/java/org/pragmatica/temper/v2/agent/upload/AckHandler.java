package org.pragmatica.temper.v2.agent.upload;

import java.util.List;
import java.util.function.Consumer;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.entry.AnswerExtras;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// STUB (red first).
public record AckHandler(UploadBuffer buffer, Consumer<String> log) implements AnswerExtras {
    public AckHandler(UploadBuffer buffer, Consumer<String> log) {
        this.buffer = buffer;
        this.log = log;
        Components.nonNull(this);
    }

    public static AckHandler ackHandler(UploadBuffer buffer, Consumer<String> log) {
        return new AckHandler(buffer, log);
    }

    @Override
    public Result<Unit> apply(AnswerBody answer) {
        return acknowledge(answer.acks());
    }

    public Result<Unit> acknowledge(List<TicketId> acks) {
        return success(unit());
    }
}
