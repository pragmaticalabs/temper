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
import org.pragmatica.temper.v2.agent.adapter.GcTickets;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S4H-GC-POM-2 item 1, the reading of the live layout `tickets/<id>/`: a ticket is acknowledged when its ack cleanup finished, that is when NONE of `AckHandler.DELETE_ORDER`'s files is in its directory (dated by the
/// directory); the `uploaded` mark is one of them, so a stored record that has not been acked is not acknowledged.
class GcTicketsTest {
    private static final Instant THEN = Instant.parse("2026-11-01T00:00:00Z");

    @TempDir
    Path tickets;

    @TempDir
    Path workspaces;

    private Path ticket(String id, String... files) throws IOException {
        var dir = Files.createDirectories(tickets.resolve(id));

        for (var file : files) {
            Files.writeString(dir.resolve(file), "x");
            Files.setLastModifiedTime(dir.resolve(file), FileTime.from(THEN));
        }
        Files.setLastModifiedTime(dir, FileTime.from(THEN.plusSeconds(60)));
        return dir;
    }

    private Option<Instant> acknowledgedAt(String id) {
        return OnDiskGcTickets.read(tickets).unwrap().stream().filter(ticket -> ticket.id().equals(id)).findFirst().orElseThrow().acknowledgedAt();
    }

    @Test
    void aStoredRecordWhoseAckHasNotCleanedItIsNotAcknowledged() throws IOException {
        ticket("t1", UploadPaths.ARCHIVE, UploadPaths.UPLOADED);
        ticket("t6", UploadPaths.UPLOADED);

        assertThat(List.of("t1", "t6")).allSatisfy(id -> assertThat(acknowledgedAt(id)).isEqualTo(Option.<Instant> none()));
    }

    @Test
    void aFinishedCleanupIsAcknowledgedAtItsDirectory() throws IOException {
        ticket("t2");

        assertThat(acknowledgedAt("t2")).isEqualTo(Option.some(THEN.plusSeconds(60)));
    }

    @Test
    void aTicketWithABookFileAndNoMarkIsNotAcknowledged() throws IOException {
        ticket("t3", BookPaths.ACCEPT);
        ticket("t4", BookPaths.DURABLE, BookPaths.SEALED);
        ticket("t5", UploadPaths.ARCHIVE);

        assertThat(List.of("t3", "t4", "t5")).allSatisfy(id -> assertThat(acknowledgedAt(id)).isEqualTo(Option.<Instant> none()));
    }

    @Test
    void noTicketsDirectoryIsNoTickets() {
        assertThat(OnDiskGcTickets.read(tickets.resolve("absent")).unwrap()).isEmpty();
    }

    @Test
    void aWorkspaceWithNoTicketDirectoryIsAnOrphanDatedByItself() throws IOException {
        ticket("t7");
        Files.setLastModifiedTime(Files.createDirectories(workspaces.resolve("t7")), FileTime.from(THEN));
        Files.setLastModifiedTime(Files.createDirectories(workspaces.resolve("t8")), FileTime.from(THEN.plusSeconds(5)));

        var orphans = GcTickets.orphans(workspaces, OnDiskGcTickets.read(tickets).unwrap()).unwrap();

        assertThat(orphans).extracting(GcTicket::id).containsExactly("t8");
        assertThat(orphans.getFirst().acknowledgedAt()).isEqualTo(Option.some(THEN.plusSeconds(5)));
    }
}
