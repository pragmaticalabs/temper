package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.gc.GcTicket;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The collector's reading of the live layout `tickets/<id>/` (C-S4H-GC-POM item 1): which tickets are acknowledged, and since when. No scanner of the controller's acks: the disk says it.
/// - the record is stored: `UploadPaths.UPLOADED` is there, dated by the mark's own modification time;
/// - the ack cleanup finished: `AckHandler` removes the book files in a fixed order and the `uploaded` mark LAST, so a ticket directory holding none of [#BOOK_FILES] and no mark has been
///   cleaned; it is dated by the directory's own modification time, which is the moment of its last removal. [guess: the ruling names the mark alone, but the cleanup deletes the mark, so the mark alone
///   would collect a ticket only between the controller's `201` and its ack; settle: CTO]
/// A ticket with a book file and no mark (not yet sealed, or sealed and not stored) has no acknowledgement: nothing of it is deleted. A path that cannot be read fails the read, never reads as
/// unacknowledged-and-fine (C-S2-HOSTREAD): the collector then deletes nothing this period.
public sealed interface GcTickets {
    /// What a ticket directory still holds until its ack cleanup has run (`AckHandler.DELETE_ORDER` without the mark).
    List<String> BOOK_FILES = List.of(UploadPaths.ARCHIVE,
                                      UploadPaths.LOG_TAIL,
                                      UploadPaths.REPORTS,
                                      BookPaths.ACCEPT,
                                      BookPaths.GRANT,
                                      BookPaths.DURABLE,
                                      BookPaths.SEALED);

    static Result<List<GcTicket>> read(Path tickets) {
        var files = HostAdapters.rootedFiles(tickets);

        return names(tickets).flatMap(ids -> Result.allOf(ids.stream().map(id -> ticket(tickets, files, id)).toList()));
    }

    /// The ticket directories' names; a tickets directory proven absent has none, one that cannot be listed is a failure.
    private static Result<List<String>> names(Path tickets) {
        return HostDirectories.rootedDirectories(tickets)
                              .subdirectories("/")
                              .fold(cause -> cause instanceof HostError.Absent
                                             ? success(List.<String> of())
                                             : cause.<List<String>> result(),
                                    names -> success(names));
    }

    private static Result<GcTicket> ticket(Path tickets, HostFiles files, String id) {
        return acknowledgedAt(tickets.resolve(id), files, id).map(at -> GcTicket.gcTicket(id, at));
    }

    private static Result<Option<Instant>> acknowledgedAt(Path directory, HostFiles files, String id) {
        return files.present(inside(id, UploadPaths.UPLOADED))
                    .flatMap(stored -> stored
                                       ? modified(directory.resolve(UploadPaths.UPLOADED))
                                       : cleaned(directory, files, id));
    }

    private static Result<Option<Instant>> cleaned(Path directory, HostFiles files, String id) {
        return Result.allOf(BOOK_FILES.stream().map(name -> files.present(inside(id, name))).toList()).flatMap(found -> found.stream()
                                                                                                                             .anyMatch(present -> present)
                                                                                                                        ? success(none())
                                                                                                                        : modified(directory));
    }

    private static Result<Option<Instant>> modified(Path path) {
        return Result.lift(thrown -> HostAdapters.failure(thrown,
                                                          path.toString()),
                           () -> Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant())
                     .map(at -> some(at));
    }

    private static String inside(String id, String name) {
        return "/" + id + "/" + name;
    }

    record unused() implements GcTickets {}
}
