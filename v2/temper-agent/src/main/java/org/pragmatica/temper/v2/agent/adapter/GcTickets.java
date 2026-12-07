package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.gc.GcTicket;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.upload.AckHandler;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The collector's reading of the live layout (C-S4H-GC-POM-2 item 1): which tickets are acknowledged, and since when. No scanner of the controller's acks: the disk says it. A ticket is acknowledged when NONE of
/// `AckHandler.DELETE_ORDER`'s files is in its directory `tickets/<id>/` (the list is the handler's own, read here and never copied): the ack cleanup removes them in that order, the `uploaded` mark last, so the
/// last removal is what made the ticket acknowledged and the directory's own modification time is the moment. A ticket that still holds one (not yet sealed, sealed and not stored, stored and not yet acked) has no
/// acknowledgement: nothing of it is deleted. A path that cannot be read fails the read, never reads as unacknowledged-and-fine (C-S2-HOSTREAD): the collector then deletes nothing this period.
///
/// A workspace `ws/<id>` with no `tickets/<id>` (an orphan: its ticket directory went first, by a revoke, or a crash between the two deletions) is dated by itself: its ticket directory was written BEFORE it, so an
/// absent one means the ticket is gone, not that it is not yet there (`DiskTicketCreation.create` writes the directory at the accept; `JobStart` reads that accept, `JobStart.java:61`, before it begins the preparation
/// that makes the workspace, `JobStart.java:74`).
public sealed interface GcTickets {
    static Result<List<GcTicket>> read(Path tickets) {
        var files = HostAdapters.rootedFiles(tickets);

        return names(tickets).flatMap(ids -> Result.allOf(ids.stream().map(id -> ticket(tickets, files, id)).toList()));
    }

    /// The same reading over the agent's own listing of the tickets (`TicketFiles`), which the poll that handed the collection read once: a ticket proven settled is not read again (a ticket stored and not yet acknowledged
    /// has no acknowledgement, a ticket cleaned is dated by its directory's time, which the listing carried), and the others are read as `read(Path)` reads them.
    static Result<List<GcTicket>> read(Path tickets, TicketFiles known) {
        var files = HostAdapters.rootedFiles(tickets);

        return known.tickets()
                    .flatMap(ids -> Result.allOf(ids.stream()
                                                    .map(id -> settled(known, id).or(() -> ticket(tickets,
                                                                                                  files,
                                                                                                  id.value())))
                                                    .toList()));
    }

    private static Option<Result<GcTicket>> settled(TicketFiles known, TicketId id) {
        return known.settled(id)
               ? some(success(GcTicket.gcTicket(id.value(), known.acknowledgedAt(id))))
               : none();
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

    /// The workspaces `ws/<id>` whose ticket directory is not among `known` (the tickets read), each dated by itself: an acknowledged ticket for the plan, whose ticket directory target is already gone.
    static Result<List<GcTicket>> orphans(Path workspaces, List<GcTicket> known) {
        return names(workspaces).flatMap(ids -> Result.allOf(ids.stream()
                                                                .filter(id -> known.stream()
                                                                                   .noneMatch(ticket -> ticket.id()
                                                                                                              .equals(id)))
                                                                .map(id -> modified(workspaces.resolve(id)).map(at -> GcTicket.gcTicket(id,
                                                                                                                                        at)))
                                                                .toList()));
    }

    private static Result<GcTicket> ticket(Path tickets, HostFiles files, String id) {
        return acknowledgedAt(tickets.resolve(id), files, id).map(at -> GcTicket.gcTicket(id, at));
    }

    private static Result<Option<Instant>> acknowledgedAt(Path directory, HostFiles files, String id) {
        return Result.allOf(AckHandler.DELETE_ORDER.stream().map(name -> files.present(inside(id, name))).toList()).flatMap(found -> found.stream()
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
