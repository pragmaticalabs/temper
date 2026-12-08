package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.gc.GcPlan;

import static org.assertj.core.api.Assertions.assertThat;

/// #258 C-258-ORDER, the pin of C-V2-TICKET-SCAN-2 on the GC path. `TicketListingGrowsWithTheTicketsDirectoryTest` pins a quiet poll at 0 reads over settled, stored, un-acked tickets whose files are all young; here the same tickets have
/// the collector's clock running on them: `accept.json` of some is past the ticket life (`GcPlan.TICKET_LIFE`: GC due, they are collected) and of the rest a day short of it (GC pending, each one's birth is read by the collector every
/// poll). The collector dates each by the birth cached at its classification (`TicketIndex`), so once the due ones are gone a quiet poll reads no ticket file at all, whatever the number of tickets left.
/// FAILING INPUT: a collector that reads `accept.json`'s time per ticket per poll reads one file per stored ticket in the quiet poll.
class GcQuietPollReadsNoStoredTicketTest {
    private static final int DUE = 100;
    private static final int PENDING = 400;

    private static void aged(Path file, Duration age) throws IOException {
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(age)));
    }

    @Test
    void onceTheDueTicketsAreCollectedAQuietPollReadsNoFileOfTheStoredUnackedOnes(@TempDir Path root, @TempDir Path templateState, @TempDir Path state) throws Exception {
        var template = SettledTicketsFixture.template(root, templateState);
        var counted = CountedPoll.over(root, state, tickets -> {
            var ids = SettledTicketsFixture.settle(template, tickets, 1000, DUE + PENDING);

            for (var i = 0; i < ids.size(); i++) {
                aged(tickets.resolve(ids.get(i)).resolve(BookPaths.ACCEPT), i < DUE ? GcPlan.TICKET_LIFE.plusDays(1) : GcPlan.TICKET_LIFE.minusDays(1));
            }
        });
        var gone = false;

        for (var poll = 0; poll < 4 && !gone; poll++) {
            counted.poll();
            try (var children = Files.list(counted.tickets())) {
                gone = children.count() == PENDING;
            }
        }
        assertThat(gone).as("the tickets past the ticket life are collected and the others stay").isTrue();
        counted.poll();
        var quiet = counted.poll();

        System.out.println("GC-QUIET " + quiet.counts().line());
        assertThat(quiet.counts().fileReads()).as("ticket-file reads of a quiet poll over %d stored, un-acked tickets with the collector running", PENDING).isEqualTo(0);
        assertThat(quiet.counts().listings()).as("listings of tickets/ per quiet poll").isEqualTo(1);
    }
}
