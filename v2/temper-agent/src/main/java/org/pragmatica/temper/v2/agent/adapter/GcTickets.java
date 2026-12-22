package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.gc.GcQuarantined;
import org.pragmatica.temper.v2.agent.gc.GcTicket;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.upload.AckHandler;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The collector's reading of the live layout (C-S4H-GC-POM-2 item 1, #258): which tickets are acknowledged, and since when, and which are unsettled. No scanner of the controller's acks: the disk says it. A ticket is acknowledged when NONE of
/// `AckHandler.DELETE_ORDER`'s files is in its directory `tickets/<id>/` (the list is the handler's own, read here and never copied): the ack cleanup removes them in that order, the `uploaded` mark last, so the
/// last removal is what made the ticket acknowledged and the directory's own modification time is the moment. A ticket that still holds one (accepted, started, sealed, stored and not yet acked, or acked but never stored) is unsettled:
/// it is dated by its own files and collected at [GcPlan#TICKET_LIFE] all the same (C-V2-GC-LIMITS). A path that cannot be read fails the read, never reads as unacknowledged-and-fine (C-S2-HOSTREAD): the collector then deletes nothing this period.
///
/// A workspace `ws/<id>` with no `tickets/<id>` (an orphan: its ticket directory went first, by a revoke, or a crash between the two deletions) is dated by itself: its ticket directory was written BEFORE it, so an
/// absent one means the ticket is gone, not that it is not yet there (`DiskTicketCreation.create` writes the directory at the accept; `JobStart` reads that accept, `JobStart.java:61`, before it begins the preparation
/// that makes the workspace, `JobStart.java:74`).
public sealed interface GcTickets {
    /// The same reading over the agent's own listing of the tickets (`TicketFiles`), which the poll that handed the collection read once: a ticket proven settled is not read again (a ticket stored and not yet acknowledged
    /// is unsettled with the birth the poll cached at its classification, a ticket cleaned is acknowledged at its directory's time, which the listing carried), and the others are read from their files.
    static Result<List<GcTicket>> read(Path tickets, TicketFiles known) {
        var files = HostAdapters.rootedFiles(tickets);

        return known.tickets()
                    .flatMap(ids -> Result.allOf(ids.stream()
                                                    .map(id -> settled(known, id).or(() -> ticket(tickets,
                                                                                                  files,
                                                                                                  id.value())))
                                                    .toList()))
                    .map(found -> found.stream()
                                       .flatMap(Option::stream)
                                       .toList());
    }

    private static Option<Result<Option<GcTicket>>> settled(TicketFiles known, TicketId id) {
        return known.settled(id)
               ? gcTicket(known, id).map(found -> success(some(found)))
               : none();
    }

    private static Option<GcTicket> gcTicket(TicketFiles known, TicketId id) {
        return known.settledHash(id)
                    .isPresent()
               ? known.born(id)
                      .map(born -> GcTicket.unsettled(id.value(),
                                                      born,
                                                      none()))
               : known.acknowledgedAt(id)
                      .map(at -> GcTicket.acknowledged(id.value(),
                                                       at));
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

    /// The directories `directory/<id>` (the workspaces, then the out directories) whose ticket is not among `known` (the tickets read), each dated by itself: an acknowledged ticket for the plan, whose ticket directory target is already gone.
    /// An out directory with neither ticket nor workspace is such an orphan too (`DiskTicketCreation` and the preparation make the ticket directory first, and the workspace before the unit's out directory has anything in it, but a
    /// preparation that failed early, or a collection that removed the workspace and the ticket and failed on the out directory, leaves it alone).
    static Result<List<GcTicket>> orphans(Path directory, List<GcTicket> known) {
        return names(directory).flatMap(ids -> Result.allOf(ids.stream()
                                                               .filter(id -> known.stream()
                                                                                  .noneMatch(ticket -> ticket.id()
                                                                                                             .equals(id)))
                                                               .map(id -> modified(directory.resolve(id)).map(at -> GcTicket.acknowledged(id,
                                                                                                                                          at)))
                                                               .toList()));
    }

    /// The records in the quarantine directory, each dated by its own directory (made at the move); a quarantine directory proven absent holds none.
    static Result<List<GcQuarantined>> quarantined(Path directory) {
        return names(directory).flatMap(ids -> Result.allOf(ids.stream()
                                                               .map(id -> modified(directory.resolve(id)).map(at -> GcQuarantined.quarantined(id,
                                                                                                                                              at)))
                                                               .toList()));
    }

    /// #516 item 4: a listed ticket whose directory vanished before it was read (collected or revoked meanwhile) is gone, `none`, and never fails the whole collection (design-out: nothing of it is left to collect); any other read failure still fails it (C-S2-HOSTREAD).
    private static Result<Option<GcTicket>> ticket(Path tickets, HostFiles files, String id) {
        return present(tickets, files, id).fold(cause -> cause instanceof HostError.Absent
                                                         ? success(Option.<GcTicket> none())
                                                         : cause.<Option<GcTicket>> result(),
                                                found -> success(some(found)));
    }

    private static Result<GcTicket> present(Path tickets, HostFiles files, String id) {
        var directory = tickets.resolve(id);

        return Result.allOf(AckHandler.DELETE_ORDER.stream().map(name -> files.present(inside(id, name))).toList()).flatMap(found -> found.contains(true)
                                                                                                                                     ? unsettled(directory,
                                                                                                                                                 id,
                                                                                                                                                 held(found))
                                                                                                                                     : modified(directory).map(at -> GcTicket.acknowledged(id,
                                                                                                                                                                                           at)));
    }

    /// The files of `AckHandler.DELETE_ORDER` the ticket holds.
    private static Set<String> held(List<Boolean> found) {
        return IntStream.range(0,
                               found.size())
                        .filter(found::get)
                        .mapToObj(AckHandler.DELETE_ORDER::get)
                        .collect(Collectors.toSet());
    }

    /// Born at `accept.json`'s own modification time (written once, `DiskTicketCreation.create`: no later write of the ticket moves it), the directory's where that is gone; unstored since `record.json`'s (written once, `DiskRecordWriter`)
    /// when the record has not been marked uploaded.
    private static Result<GcTicket> unsettled(Path directory, String id, Set<String> held) {
        return born(directory, held).flatMap(born -> unstoredSince(directory, held).map(since -> GcTicket.unsettled(id,
                                                                                                                    born,
                                                                                                                    since)));
    }

    private static Result<Instant> born(Path directory, Set<String> held) {
        return held.contains(BookPaths.ACCEPT)
               ? modified(directory.resolve(BookPaths.ACCEPT))
               : modified(directory);
    }

    private static Result<Option<Instant>> unstoredSince(Path directory, Set<String> held) {
        return held.contains(BookPaths.SEALED) && !held.contains(UploadPaths.UPLOADED)
               ? modified(directory.resolve(BookPaths.SEALED)).map(at -> Option.some(at))
               : success(none());
    }

    private static Result<Instant> modified(Path path) {
        return Result.lift(thrown -> HostAdapters.failure(thrown, path.toString()),
                           () -> Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant());
    }

    private static String inside(String id, String name) {
        return "/" + id + "/" + name;
    }

    record unused() implements GcTickets {}
}
