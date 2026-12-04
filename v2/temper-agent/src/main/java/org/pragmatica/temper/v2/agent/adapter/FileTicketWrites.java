package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.TicketWrites;


/// `<tickets dir>/<id>/accept.json`, deleted in place (WP12a). RED STUB: deletes nothing.
public sealed interface FileTicketWrites {
    static TicketWrites fileTicketWrites(Path ticketsDir) {
        return id -> Result.success(Unit.unit());
    }

    record unused() implements FileTicketWrites {}
}
