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
import org.pragmatica.temper.v2.agent.adapter.GcTickets;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S4H-GC-POM item 1, the reading of the live layout `tickets/<id>/`: a ticket is acknowledged when its record is stored (`uploaded`, dated by the mark) or when its ack cleanup finished (no book file and no mark,
/// dated by the directory); a ticket with a book file and no mark is not acknowledged, and neither is one that is only a plain file.
class GcTicketsTest {
    private static final Instant THEN = Instant.parse("2026-11-01T00:00:00Z");

    @TempDir
    Path tickets;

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
        return GcTickets.read(tickets).unwrap().stream().filter(ticket -> ticket.id().equals(id)).findFirst().orElseThrow().acknowledgedAt();
    }

    @Test
    void aStoredRecordIsAcknowledgedAtTheMark() throws IOException {
        ticket("t1", UploadPaths.ARCHIVE, UploadPaths.UPLOADED);

        assertThat(acknowledgedAt("t1")).isEqualTo(Option.some(THEN));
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
        assertThat(GcTickets.read(tickets.resolve("absent")).unwrap()).isEmpty();
    }
}
