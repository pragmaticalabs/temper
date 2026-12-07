package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.DiskTickets;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// The production `TicketFiles` reads `tickets/<id>/` under the state directory: the ids by directory name, a file's text, a file
/// proven absent as `none`. A tickets directory that is not there is an empty book (the host's proof of absence); one that cannot be
/// listed fails the read, never an empty book (C-S2-HOSTREAD). A directory whose name is not a ticket id is skipped and logged once, never a stop of the listing (C-V274).
class DiskTicketsReadsTheTicketDirectoriesTest {
    private static DiskTickets over(Path root, String dir) {
        return DiskTickets.diskTickets(HostDirectories.rootedDirectories(Path.of("/")), HostAdapters.rootedFiles(Path.of("/")), dir);
    }

    @Test
    void listsTheIdsAndReadsFiles(@TempDir Path state) throws Exception {
        var tickets = state.resolve("tickets");
        Files.createDirectories(tickets.resolve("b00000000002"));
        Files.createDirectories(tickets.resolve("a00000000001"));
        Files.writeString(tickets.resolve("a00000000001").resolve("accept.json"), "{\"x\":1}");

        var files = over(state, tickets.toString());

        assertThat(files.tickets().unwrap()).containsExactly(TicketId.fromWire("a00000000001"), TicketId.fromWire("b00000000002"));
        assertThat(files.find(TicketId.fromWire("a00000000001"), "accept.json").unwrap()).isEqualTo(Option.some("{\"x\":1}"));
        assertThat(files.find(TicketId.fromWire("b00000000002"), "accept.json").unwrap()).isEqualTo(Option.none());
    }

    @Test
    void aTicketsDirectoryThatIsNotThere_isAnEmptyBook(@TempDir Path state) {
        assertThat(over(state, state.resolve("tickets").toString()).tickets().unwrap()).isEmpty();
    }

    @Test
    void aTicketsPathThatIsAFile_failsTheListing(@TempDir Path state) throws Exception {
        Files.writeString(state.resolve("tickets"), "not a directory");

        assertThat(over(state, state.resolve("tickets").toString()).tickets().isFailure()).isTrue();
    }

    @Test
    void aStrayDirectoryBesideTickets_isSkippedAndLoggedOncePerName(@TempDir Path state) throws Exception {
        var tickets = state.resolve("tickets");
        Files.createDirectories(tickets.resolve("a00000000001"));
        Files.createDirectories(tickets.resolve("b00000000002"));
        Files.createDirectories(tickets.resolve("cleaned"));
        var lines = new ArrayList<String>();
        var files = DiskTickets.diskTickets(HostDirectories.rootedDirectories(Path.of("/")),
                                            HostAdapters.rootedFiles(Path.of("/")),
                                            tickets.toString(),
                                            lines::add);

        assertThat(files.refresh().isSuccess()).isTrue();
        assertThat(files.tickets().unwrap()).containsExactly(TicketId.fromWire("a00000000001"), TicketId.fromWire("b00000000002"));
        assertThat(files.refresh().isSuccess()).isTrue();

        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).contains("cleaned");
    }

    @Test
    void aStrayDirectoryBesideTickets_doesNotStopTheCollectorsReading(@TempDir Path tickets) throws Exception {
        Files.createDirectories(tickets.resolve("t00000000001"));
        Files.createDirectories(tickets.resolve("t00000000002"));
        Files.createDirectories(tickets.resolve("cleaned"));

        assertThat(OnDiskGcTickets.read(tickets).unwrap()).hasSize(2);
    }
}
