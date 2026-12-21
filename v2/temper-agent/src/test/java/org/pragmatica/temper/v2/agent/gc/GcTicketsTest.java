package org.pragmatica.temper.v2.agent.gc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.OnDiskGcTickets;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.agent.adapter.GcTickets;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S4H-GC-POM-2 item 1, the reading of the live layout `tickets/<id>/`: a ticket is acknowledged when its ack cleanup finished, that is when NONE of `AckHandler.DELETE_ORDER`'s files is in its directory (dated by the
/// directory); the `uploaded` mark is one of them, so a stored record that has not been acked is not acknowledged but unsettled (#258, C-V2-GC-LIMITS): born at `accept.json`'s own mtime (the directory's where it is gone),
/// unstored since `record.json`'s while the record is not marked uploaded.
class GcTicketsTest {
    private static final Instant THEN = Instant.parse("2026-11-01T00:00:00Z");

    @TempDir
    Path tickets;

    @TempDir
    Path workspaces;

    @TempDir
    Path outputs;

    private Path ticket(String id, String... files) throws IOException {
        var dir = Files.createDirectories(tickets.resolve(id));

        for (var file : files) {
            Files.writeString(dir.resolve(file), "x");
            Files.setLastModifiedTime(dir.resolve(file), FileTime.from(THEN));
        }
        Files.setLastModifiedTime(dir, FileTime.from(THEN.plusSeconds(60)));
        return dir;
    }

    private GcTicket read(String id) {
        return OnDiskGcTickets.read(tickets).unwrap().stream().filter(ticket -> ticket.id().equals(id)).findFirst().orElseThrow();
    }

    private Option<Instant> acknowledgedAt(String id) {
        return read(id) instanceof GcTicket.Acknowledged acknowledged
               ? Option.some(acknowledged.at())
               : Option.none();
    }

    private Instant at(Path file, Instant when) throws IOException {
        Files.setLastModifiedTime(file, FileTime.from(when));
        return when;
    }

    @Test
    void aStoredRecordWhoseAckHasNotCleanedItIsUnsettledNotAcknowledged() throws IOException {
        ticket("t00000000001", UploadPaths.ARCHIVE, UploadPaths.UPLOADED);
        ticket("t00000000006", UploadPaths.UPLOADED);

        assertThat(List.of("t00000000001", "t00000000006")).allSatisfy(id -> assertThat(acknowledgedAt(id)).isEqualTo(Option.<Instant> none()));
    }

    @Test
    void aFinishedCleanupIsAcknowledgedAtItsDirectory() throws IOException {
        ticket("t00000000002");

        assertThat(acknowledgedAt("t00000000002")).isEqualTo(Option.some(THEN.plusSeconds(60)));
    }

    @Test
    void aTicketWithABookFileAndNoMarkIsUnsettledNotAcknowledged() throws IOException {
        ticket("t00000000003", BookPaths.ACCEPT);
        ticket("t00000000004", BookPaths.DURABLE, BookPaths.SEALED);
        ticket("t00000000005", UploadPaths.ARCHIVE);

        assertThat(List.of("t00000000003", "t00000000004", "t00000000005")).allSatisfy(id -> assertThat(acknowledgedAt(id)).isEqualTo(Option.<Instant> none()));
    }

    @Test
    void anUnsettledTicketIsBornAtItsAcceptFileNotAtItsDirectory() throws IOException {
        var dir = ticket("t00000000009", BookPaths.ACCEPT, BookPaths.GRANT);
        var accepted = at(dir.resolve(BookPaths.ACCEPT), THEN.minusSeconds(3600));

        at(dir.resolve(BookPaths.GRANT), THEN.plusSeconds(500));
        at(dir, THEN.plusSeconds(9000));

        assertThat(read("t00000000009")).isEqualTo(GcTicket.unsettled("t00000000009", accepted, Option.none()));
    }

    @Test
    void anUnsettledTicketWithoutAcceptFileIsBornAtItsDirectory() throws IOException {
        ticket("t00000000010", UploadPaths.ARCHIVE);

        assertThat(read("t00000000010")).isEqualTo(GcTicket.unsettled("t00000000010", THEN.plusSeconds(60), Option.none()));
    }

    @Test
    void aSealedRecordNotMarkedUploadedIsUnstoredSinceItWasSealed() throws IOException {
        var dir = ticket("t00000000011", BookPaths.ACCEPT, BookPaths.DURABLE, BookPaths.SEALED);
        var sealed = at(dir.resolve(BookPaths.SEALED), THEN.plusSeconds(777));

        assertThat(read("t00000000011")).isEqualTo(GcTicket.unsettled("t00000000011", THEN, Option.some(sealed)));
    }

    @Test
    void aSealedRecordMarkedUploadedIsNotUnstored() throws IOException {
        ticket("t00000000012", BookPaths.ACCEPT, BookPaths.DURABLE, BookPaths.SEALED, UploadPaths.UPLOADED);

        assertThat(read("t00000000012")).isEqualTo(GcTicket.unsettled("t00000000012", THEN, Option.none()));
    }

    @Test
    void noTicketsDirectoryIsNoTickets() {
        assertThat(OnDiskGcTickets.read(tickets.resolve("absent")).unwrap()).isEmpty();
    }

    @Test
    void aWorkspaceWithNoTicketDirectoryIsAnOrphanDatedByItself() throws IOException {
        ticket("t00000000007");
        Files.setLastModifiedTime(Files.createDirectories(workspaces.resolve("t00000000007")), FileTime.from(THEN));
        Files.setLastModifiedTime(Files.createDirectories(workspaces.resolve("t00000000008")), FileTime.from(THEN.plusSeconds(5)));

        var orphans = GcTickets.orphans(workspaces, OnDiskGcTickets.read(tickets).unwrap()).unwrap();

        assertThat(orphans).extracting(GcTicket::id).containsExactly("t00000000008");
        assertThat(orphans.getFirst()).isEqualTo(GcTicket.acknowledged("t00000000008", THEN.plusSeconds(5)));
    }

    @Test
    void anOutDirectoryWithNeitherTicketNorWorkspaceIsAnOrphanDatedByItself() throws IOException {
        ticket("t00000000013");
        Files.createDirectories(outputs.resolve("t00000000013"));
        Files.setLastModifiedTime(Files.createDirectories(outputs.resolve("t00000000015")), FileTime.from(THEN.plusSeconds(7)));

        assertThat(GcTickets.orphans(outputs, OnDiskGcTickets.read(tickets).unwrap()).unwrap()).containsExactly(GcTicket.acknowledged("t00000000015", THEN.plusSeconds(7)));
    }

    private static TicketFiles listing(List<TicketId> ids, java.util.Set<TicketId> settled, Instant born, Instant acknowledged) {
        return new TicketFiles() {
            @Override
            public Result<List<TicketId>> tickets() {
                return Result.success(ids);
            }

            @Override
            public Result<Option<String>> find(TicketId id, String file) {
                return Result.success(Option.none());
            }

            @Override
            public boolean settled(TicketId id) {
                return settled.contains(id);
            }

            @Override
            public Option<String> settledHash(TicketId id) {
                return id.value().startsWith("s") ? Option.some("hash") : Option.none();
            }

            @Override
            public Option<Instant> born(TicketId id) {
                return id.value().startsWith("s") ? Option.some(born) : Option.none();
            }

            @Override
            public Option<Instant> acknowledgedAt(TicketId id) {
                return id.value().startsWith("c") ? Option.some(acknowledged) : Option.none();
            }
        };
    }

    /// #258 C-258-ORDER: a ticket the poll proved settled is dated from what the poll's index carries, with no read of the ticket's files: a stored, un-acked one is unsettled and born at the birth cached at its classification,
    /// a cleaned one is acknowledged at its directory's time. FAILING INPUT: the ticket directories of the settled ids do not exist, so any read of them fails the whole reading.
    @Test
    void aSettledTicketIsDatedFromTheIndexAndNoFileOfItIsRead() {
        var stored = TicketId.ticketId("s00000000001").unwrap();
        var cleaned = TicketId.ticketId("c00000000001").unwrap();
        var born = THEN.minusSeconds(3600);
        var known = listing(List.of(stored, cleaned), java.util.Set.of(stored, cleaned), born, THEN);

        assertThat(GcTickets.read(tickets, known).unwrap()).containsExactlyInAnyOrder(GcTicket.unsettled(stored.value(), born, Option.none()),
                                                                                       GcTicket.acknowledged(cleaned.value(), THEN));
    }

    @Test
    void aTicketNotSettledIsReadFromTheDisk() throws IOException {
        ticket("t00000000001", BookPaths.ACCEPT, UploadPaths.UPLOADED);
        var id = TicketId.ticketId("t00000000001").unwrap();

        assertThat(GcTickets.read(tickets, listing(List.of(id), java.util.Set.of(), THEN, THEN)).unwrap())
            .containsExactly(GcTicket.unsettled(id.value(), THEN, Option.none()));
    }

    /// C-V274-GUESSES (2): GC due on the cached path. A settled, stored, un-acked ticket whose cached birth is past the ticket life is planned for collection (out, workspace, directory) from the index alone, and the same ticket a second
    /// before its life ends is not. The ticket directory does not exist, so nothing of it is read.
    @Test
    void aSettledStoredTicketPastItsLifeIsCollectedFromTheCachedBirth() {
        var stored = TicketId.ticketId("s00000000002").unwrap();
        var now = THEN.plus(GcPlan.TICKET_LIFE).plusSeconds(1);
        var known = listing(List.of(stored), java.util.Set.of(stored), THEN, THEN);
        var read = GcTickets.read(tickets, known).unwrap();

        assertThat(GcPlan.plan(now, GcFixture.KEEP, read)).containsExactly(new GcTarget.Output(stored.value()), new GcTarget.JobDir(stored.value()), new GcTarget.Workspace(stored.value()), new GcTarget.TicketDir(stored.value()));
        assertThat(GcPlan.plan(THEN.plus(GcPlan.TICKET_LIFE).minusSeconds(1), GcFixture.KEEP, read)).isEmpty();
    }

    /// #516 item 4 / #505: a ticket listed by the poll whose directory vanished before the read is gone, not a failure of the whole collection.
    @Test
    void aListedTicketWhoseDirectoryVanishedIsSkippedNotFailed() throws IOException {
        ticket("t00000000002", BookPaths.ACCEPT, UploadPaths.UPLOADED);
        var vanished = TicketId.ticketId("t00000000001").unwrap();
        var here = TicketId.ticketId("t00000000002").unwrap();

        assertThat(GcTickets.read(tickets, listing(List.of(vanished, here), java.util.Set.of(), THEN, THEN)).unwrap())
            .containsExactly(GcTicket.unsettled(here.value(), THEN, Option.none()));
    }
}
