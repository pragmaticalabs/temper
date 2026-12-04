package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The writer until S2 WP8 merges its job book files and units: it writes no `accept.json` and starts no unit, so an offer the
/// agent accepts ends this poll with an unwired failure and the controller offers it again; a refusal needs no write and stands.
/// It exists only so `AgentMain` wires the decisions (`HostBook`) before the writes.
public record UnwiredWriter() implements BookWriter {
    @Override
    public Result<Unit> accept(AcceptRecord record) {
        return AgentError.Unwired.unwired("job book writer (accept)").result();
    }

    @Override
    public Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq) {
        return success(Option.none());
    }

    @Override
    public Result<Unit> start(TicketId id) {
        return AgentError.Unwired.unwired("job book writer (start)").result();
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
