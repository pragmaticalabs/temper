package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.TicketWrites;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// `<tickets dir>/<id>/accept.json`, deleted in place. `Files.deleteIfExists` is the idempotence: a file already gone is a
/// success, any other way the delete can end (a directory in its place, a denied path) is a failure that ends the poll.
public sealed interface FileTicketWrites {
    static TicketWrites fileTicketWrites(Path ticketsDir) {
        return id -> deleteAccept(ticketsDir.resolve(id.value()).resolve(BookPaths.ACCEPT),
                                  id);
    }

    private static Result<Unit> deleteAccept(Path file, TicketId id) {
        return Result.lift(thrown -> Causes.cause("The accept.json of ticket " + id.value()
                                                 + " could not be deleted: " + Causes.fromThrowable(thrown).message()),
                           (ThrowingFn0<Boolean>)() -> Files.deleteIfExists(file))
                     .mapToUnit();
    }

    record unused() implements FileTicketWrites {}
}
