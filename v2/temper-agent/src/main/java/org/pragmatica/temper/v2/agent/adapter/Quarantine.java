package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;


/// STUB (red commit): the quarantine of a record the controller refused for good; the move is not written yet.
public record Quarantine(Path tickets, Path quarantine) {
    public static Quarantine quarantine(Path tickets, Path quarantine) {
        return new Quarantine(tickets, quarantine);
    }

    public Result<Unit> move(TicketId id) {
        return Result.success(unit());
    }
}
