package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.DiskTicketCreation;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// #258 C-V2-GC-LIMITS / C-258-ORDER: the collector dates a ticket by `accept.json`'s modification time and the agent caches it once per classification (`TicketIndex`), which is sound only while `accept.json` is
/// written once and never again. The writer is `DiskTicketCreation.create` -> `DiskRecordWriter.writeOnce` (a refusal of an existing file, then an atomic link that fails on an existing target).
/// FAILING INPUT: a second `accept.json` write for the same ticket is refused with `AlreadyRecorded`, and neither the text nor the modification time moves.
class AcceptJsonIsWrittenOnceTest {
    private static final Instant FIRST = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    void aSecondAcceptWriteIsRefusedAndTheFirstKeepsItsTextAndItsTime(@TempDir Path tickets) throws Exception {
        var id = TicketId.ticketId("t00000000001").unwrap();
        var creation = DiskTicketCreation.diskTicketCreation(tickets);
        var accept = tickets.resolve(id.value()).resolve(BookPaths.ACCEPT);

        assertThat(creation.create(id, BookPaths.ACCEPT, "first").isSuccess()).as("the first write").isTrue();
        Files.setLastModifiedTime(accept, FileTime.from(FIRST));

        var again = creation.create(id, BookPaths.ACCEPT, "second");

        assertThat(again.fold(cause -> cause, done -> null)).as("the second write is refused").isInstanceOf(UnitError.AlreadyRecorded.class);
        assertThat(Files.readString(accept)).as("the first text stands").isEqualTo("first");
        assertThat(Files.getLastModifiedTime(accept).toInstant()).as("the first time stands").isEqualTo(FIRST);
    }
}
