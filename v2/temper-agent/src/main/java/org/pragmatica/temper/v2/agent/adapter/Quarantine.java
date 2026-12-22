package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.AckHandler;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;


/// The same-host quarantine of a record the controller refused for good (`409 ticket-sealed`, C-TEMPER-516-5): `<quarantine>/<id>/` receives the result files of the ticket (`record.json`, `archive.tar`, the log tail and the reports),
/// and every other file of `AckHandler.DELETE_ORDER` is deleted, so the ticket directory reads as an acknowledged one afterwards (`GcTickets`): no sealed-and-unstored record is left for the `upload-overdue` timer or for `result-lost`,
/// and nothing re-seals it. Walked in `DELETE_ORDER`, one rename or delete per file, a file already gone is done: a crash midway is finished by the next call. The directory is collected after `GcPlan#QUARANTINE_LIFE` (`GcWorker`).
/// Both directories are under the agent's own state root, so a rename never crosses a file system.
public record Quarantine(Path tickets, Path quarantine) {
    private static final List<String> KEPT = List.of(UploadPaths.ARCHIVE,
                                                     UploadPaths.LOG_TAIL,
                                                     UploadPaths.REPORTS,
                                                     BookPaths.SEALED);

    public static Quarantine quarantine(Path tickets, Path quarantine) {
        return new Quarantine(tickets, quarantine);
    }

    /// Moves the ticket's result files to quarantine and clears the rest of its ticket files; the first failing step stops the walk.
    public Result<Unit> move(TicketId id) {
        var held = quarantine.resolve(id.value());
        var done = Result.lift(thrown -> HostAdapters.failure(thrown,
                                                              held.toString()),
                               () -> Files.createDirectories(held))
                         .map(_ -> unit());

        for (var name : AckHandler.DELETE_ORDER) {
            done = done.flatMap(_ -> settle(tickets.resolve(id.value()).resolve(name),
                                            held.resolve(name),
                                            KEPT.contains(name)));
        }

        return done;
    }

    /// A file that is not there is done (no existence probe: the move or the delete says so).
    private static Result<Unit> settle(Path from, Path to, boolean kept) {
        return Result.lift(thrown -> HostAdapters.failure(thrown, from.toString()),
                           () -> {
                               try {
                               if (kept) {
                               Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
                           } else {
                               Files.deleteIfExists(from);
                           }
                           } catch (NoSuchFileException gone) {
                               return unit();
                           }

                               return unit();
                           });
    }
}
