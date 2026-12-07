package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// What bounds `tickets/` (and so every poll's listing, see `TicketListingGrowsWithTheTicketsDirectoryTest`) is the collector: `GcWorker.collection`
/// (GcWorker.java:70), handed by `HostExtras.collected` (HostExtras.java:110), reached from `PollLoop.applyAnswer` (PollLoop.java:97), built at AgentMain.java:236.
/// Through the production wiring: cleaned tickets older than the seven-day life go, younger ones and every not-yet-acked one stay, so the directory is bounded by
/// (acks in the last seven days) + (tickets still in flight). A ticket that is never acked is never pruned: bounded only if the controller acks every ticket.
class GcBoundsTheTicketsListingTest {
    private static void aged(Path path, Duration age) throws IOException {
        Files.setLastModifiedTime(path, FileTime.from(Instant.now().minus(age)));
    }

    private static Path ticket(Path tickets, String id, Duration age, String... held) throws IOException {
        var dir = Files.createDirectories(tickets.resolve(id));

        for (var file : held) {
            Files.writeString(dir.resolve(file), "x");
            aged(dir.resolve(file), age);
        }
        aged(dir, age);
        return dir;
    }

    private static List<String> listed(Path tickets) throws IOException {
        try (Stream<Path> children = Files.list(tickets)) {
            return children.map(child -> child.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void ticketsPastTheirLifeAreGone_theRestStay_andTheListingIsBoundedByThem(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var tickets = Files.createDirectories(wiring.state().resolve("tickets"));
            var young = new ArrayList<String>();
            var old = new ArrayList<String>();

            for (var i = 0; i < 40; i++) {
                var id = String.format("o%011d", i);

                ticket(tickets, id, Duration.ofDays(8));
                old.add(id);
            }
            for (var i = 0; i < 5; i++) {
                var id = String.format("y%011d", i);

                ticket(tickets, id, Duration.ofDays(1));
                young.add(id);
            }
            ticket(tickets, "u00000000001", Duration.ofDays(30), UploadPaths.UPLOADED);
            young.add("u00000000001");
            var loop = wiring.loopSending(WiredFixture.quiet(quiet), new ArrayList<>(), Collections.nCopies(600, ProductionWiringFixture.running(List.of())));

            var pruned = StartPathFixture.pollsUntil(loop, () -> old.stream().noneMatch(id -> Files.exists(tickets.resolve(id))), 20);

            assertThat(pruned).as("the agent's own poll pruned every ticket past the seven-day life").isTrue();
            assertThat(listed(tickets)).as("what the next poll lists: the young and the unacked, never the old").containsExactlyInAnyOrderElementsOf(young);
        }
    }

    /// The invariant of the CTO ruling on #258: `tickets/` is age-bounded whatever the ack state, enforced by `GcPlan`. A sealed, durable ticket the controller never acked, older than the bound, is collected.
    /// The bound is the collector's existing keep, 7 days (`GcPlan.TICKET_LIFE`; CTO ruling via the lead, 12-07), applied whatever the ack state and measured from the ticket's own creation or seal time when there is no ack.
    @Test
    @Disabled("#258: GcPlan yields no target for a never-acked ticket, so it is never collected; the fix is level B after cutover")
    void anUnackedTicketPastTheBound_isCollected(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var tickets = Files.createDirectories(wiring.state().resolve("tickets"));
            var stale = ticket(tickets, "s00000000001", Duration.ofDays(8), BookPaths.SEALED, BookPaths.DURABLE, UploadPaths.UPLOADED);
            var loop = wiring.loopSending(WiredFixture.quiet(quiet), new ArrayList<>(), Collections.nCopies(600, ProductionWiringFixture.running(List.of())));

            var pruned = StartPathFixture.pollsUntil(loop, () -> !Files.exists(stale), 20);

            assertThat(pruned).as("an unacked ticket 8 days old (past the 7-day keep) was collected by the agent's own poll").isTrue();
        }
    }
}
