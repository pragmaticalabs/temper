package org.pragmatica.temper.v2.agent.upload;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.OnDiskGcTickets;
import org.pragmatica.temper.v2.agent.gc.GcTicket;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S4H-GC-POM-2 item 1: a ticket is acknowledged when NONE of `AckHandler.DELETE_ORDER`'s files is in its directory, and not while ANY of them is: the list is the handler's own (read here, never copied), so a file
/// added to the cleanup is a file that holds the collector off. The ticket is dated by its directory, which is where the last removal left its mark.
class AckedMeansNoDeleteOrderFileTest {
    private static final Instant THEN = Instant.parse("2026-11-01T00:00:00Z");

    @TempDir
    Path tickets;

    private Option<Instant> acknowledgedAt(String id) {
        return OnDiskGcTickets.read(tickets).unwrap().stream().filter(ticket -> ticket.id().equals(id)).findFirst().orElseThrow() instanceof GcTicket.Acknowledged acknowledged
               ? Option.some(acknowledged.at())
               : Option.none();
    }

    /// The ticket id (wire form) of the directory that holds this one file of the cleanup.
    private static String held(String file) {
        return "t%011d".formatted(AckHandler.DELETE_ORDER.indexOf(file) + 1);
    }

    @Test
    void theHandlersListIsNotEmpty_soTheTestBelowHasSomethingToHold() {
        assertThat(AckHandler.DELETE_ORDER).isNotEmpty();
    }

    @Test
    void aDirectoryHoldingAnyOneOfTheFilesIsNotAcknowledged() throws IOException {
        for (var file : AckHandler.DELETE_ORDER) {
            var dir = Files.createDirectories(tickets.resolve(held(file)));

            Files.writeString(dir.resolve(file), "x");
        }

        assertThat(AckHandler.DELETE_ORDER).allSatisfy(file -> assertThat(acknowledgedAt(held(file))).as(file).isEqualTo(Option.<Instant> none()));
    }

    @Test
    void aDirectoryHoldingNoneOfThemIsAcknowledgedAtItsOwnModificationTime() throws IOException {
        var dir = Files.createDirectories(tickets.resolve("t00000000099"));

        Files.writeString(dir.resolve("unit.json"), "x");
        Files.setLastModifiedTime(dir, FileTime.from(THEN));

        assertThat(acknowledgedAt("t00000000099")).isEqualTo(Option.some(THEN));
    }
}
