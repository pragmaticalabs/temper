package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.CountedPoll.Counts;

import static org.assertj.core.api.Assertions.assertThat;

/// Is the agent's per-poll work on the tickets directory bounded (the v1 defect: every probe scanned `queue/done`)? Measured over a real tickets directory holding N SETTLED tickets (`SettledTicketsFixture`: sealed,
/// durable, uploaded, ack not yet), through ONE real `PollLoop.pollOnce` over the production wiring (`CountedPoll`): every listing and every read it asks of `tickets/` is counted, from the poll thread and from the
/// background workers it hands work to. "Quiet poll" is the second `pollOnce` (the first may do work once). The listings, by `lane-poll-b-facts.md` row: the snapshot's three (`Admission.standing`, `JobBook.jobBook`,
/// `SealedHashes.sealedHashes`: rows 2-4), `HostBook.reconcile` (row 5), `SealSweep.sweep` (row 6), `HostExtras.uploaded`'s `sealedHashes` (row 4 again), the ack handler's `cleaning` (row 8) and the collector's
/// `GcTickets.read` on its worker (row 9). The reads per ticket: rows 2-4, 6, 7, 9.
class TicketListingGrowsWithTheTicketsDirectoryTest {
    /// The numbers of a WARM quiet poll after the #258 fix (before it: 8 listings, 29 reads per ticket, no constant); the numbers of a quiet poll, from `CountedPoll` (poll thread and workers together): the listings of `tickets/`, and the ticket-file reads as `CONSTANT + PER_TICKET * N`. A tripwire: a change of what the poll
    /// asks of the directory moves them. Pinned from the c11 run scan-d-probe: 8 listings (7 on the poll thread, 1 on the collection worker), 29 reads per ticket (14 poll thread, 15 workers), no constant.
    private static final int AFTER_LISTINGS = 1;
    private static final int AFTER_READS_PER_TICKET = 0;
    private static final int AFTER_READS_CONSTANT = 0;

    private static Counts quietPoll(Path root, Path state, Path template, int settled) throws IOException {
        var counted = CountedPoll.over(root, state, tickets -> SettledTicketsFixture.settle(template, tickets, 1000, settled));

        counted.poll();
        return counted.poll().counts();
    }

    @Test
    void aQuietPoll_listsTheTicketsDirectoryOnce_andReadsNoSettledTicket(@TempDir Path root, @TempDir Path templateState, @TempDir Path stateA, @TempDir Path stateB) throws Exception {
        var template = SettledTicketsFixture.template(root, templateState);
        var ten = quietPoll(root, stateA, template, 10);
        var six = quietPoll(root, stateB, template, 6000);

        System.out.println("SCAN-D N=10 " + ten.line());
        System.out.println("SCAN-D N=6000 " + six.line());
        assertThat(ten.listings()).as("listings of tickets/ per quiet poll at N=10 (after the #258 fix)").isEqualTo(AFTER_LISTINGS);
        assertThat(six.listings()).as("listings of tickets/ per quiet poll at N=6000 (after the #258 fix)").isEqualTo(AFTER_LISTINGS);
        assertThat(ten.fileReads()).as("ticket-file reads per quiet poll at N=10 (after the #258 fix)").isEqualTo(AFTER_READS_CONSTANT + AFTER_READS_PER_TICKET * 10);
        assertThat(six.fileReads()).as("ticket-file reads per quiet poll at N=6000 (#258 fix): not linear in N").isEqualTo(AFTER_READS_CONSTANT + AFTER_READS_PER_TICKET * 6000);
    }

    /// C-V2-TICKET-SCAN-2 (ii) (CTO): a quiet poll lists `tickets/` at most once. [guess] The bound is ONE listing, #258's proposal, which the CTO's ruling took. The listings counted are every one the real poll makes, the workers' included.
    @Test
    void aQuietPoll_listsTheTicketsDirectoryAtMostOnce(@TempDir Path root, @TempDir Path templateState, @TempDir Path state) throws Exception {
        var template = SettledTicketsFixture.template(root, templateState);

        assertThat(quietPoll(root, state, template, 10).listings()).as("listings of tickets/ per quiet poll (C-V2-TICKET-SCAN-2 (ii))").isLessThanOrEqualTo(1);
    }

    private static String idOf(String path) {
        var parts = path.split("/");

        return parts[parts.length - 2];
    }

    /// C-V2-TICKET-SCAN-2 (i) and its failing input (CTO). The work of a quiet poll does not grow with the number of SETTLED tickets (sealed, durable, uploaded: `SettledTicketsFixture`).
    /// CTO C-V2-TICKET-SCAN-2 confirmed: "equal" means the TOTAL ticket-file reads per quiet poll are the same number at N=10 and at N=6000, not the same count per ticket. The reads counted are every open, stat and listing the
    /// real poll (and the workers it hands work to) asks of a ticket's files; the single listing of tickets/ and the attribute reads that listing makes of the ticket directories are not counted (that is (ii)).
    /// FAILING INPUT: 6000 settled tickets plus ONE new (accepted) one. The poll must read the new one and must not read any of the 6000.
    @Test
    void aQuietPoll_readsAsManyTicketFilesAtSixThousandSettledAsAtTen_andOnlyTheNewOneOfSixThousandAndOne(@TempDir Path root, @TempDir Path templateState, @TempDir Path stateA, @TempDir Path stateB,
                                                                                                            @TempDir Path stateC) throws Exception {
        var template = SettledTicketsFixture.template(root, templateState);
        var ten = quietPoll(root, stateA, template, 10);
        var six = quietPoll(root, stateB, template, 6000);
        var settled = new HashSet<String>();
        var fresh = new ArrayList<String>();
        var counted = CountedPoll.over(root, stateC, tickets -> {
            settled.addAll(SettledTicketsFixture.settle(template, tickets, 1000, 6000));
            fresh.add(SettledTicketsFixture.accepted(template, tickets, 999_999));
        });

        counted.poll();
        var sixPlusOne = counted.poll().counts();
        var settledRead = sixPlusOne.readPaths().stream().filter(path -> settled.contains(idOf(path))).count();

        System.out.println("SCAN-D (i) N=10 fileReads=" + ten.fileReads() + " N=6000 fileReads=" + six.fileReads() + " N=6001 reads of settled=" + settledRead);
        assertThat(six.fileReads()).as("ticket-file reads per quiet poll: N=6000 settled equals N=10 settled (C-V2-TICKET-SCAN-2 (i))").isEqualTo(ten.fileReads());
        assertThat(sixPlusOne.readPaths()).as("the new ticket is read").anyMatch(path -> idOf(path).equals(fresh.getFirst()));
        assertThat(settledRead).as("reads of the 6000 settled tickets in a poll over 6000 settled plus one new (C-V2-TICKET-SCAN-2 failing input)").isZero();
    }
}
