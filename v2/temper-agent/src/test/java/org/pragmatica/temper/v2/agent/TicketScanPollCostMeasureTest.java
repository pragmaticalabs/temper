package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.CountedPoll.Poll;
import org.pragmatica.temper.v2.agent.entry.Backoff;

import static org.assertj.core.api.Assertions.assertThat;

/// What one quiet poll costs when `tickets/` holds what the collector's bound leaves in it (#258). The ruling's figure: seven days of ~800 tickets is ~6,000 ticket directories. Each is a SETTLED ticket
/// (`SettledTicketsFixture`: sealed, durable, uploaded, ack not yet; the files `GcTickets` counts as unacknowledged), made by the production seal of one ticket and copied with its id rewritten. The poll is `CountedPoll`'s:
/// ONE real `PollLoop.pollOnce` over the wiring `AgentMain.run` builds (the book, the sweep, the extras and their two workers), every listing and read it asks of `tickets/` counted; the controller's answer is a recorded
/// quiet one, so the cost is the agent's side of a poll. The wall time, the poll thread's CPU time and the process's `read` syscalls are printed and never gated, except by the disabled cutover check below.
class TicketScanPollCostMeasureTest {
    private static final int TICKETS = 6_000;
    private static final int POLLS = 5;
    /// TODAY's counts of ONE quiet poll over 6000 settled tickets (`CountedPoll`: the poll thread and the workers it handed work to, `tickets/` only), the same in every poll of the run. Pinned from the c11 run scan-d-probe (identical in each of its 5 polls and equal to the N=6000 poll of the other class); a change of what the
    /// timed poll does moves them. By `lane-poll-b-facts.md` row: listings 8 = snapshot 3 (rows 2-4) + reconcile (5) + sweep (6) + `HostExtras.uploaded` (4) + `cleaning` (8) on the poll thread, 7, + the collector's `GcTickets.read` (9) on its worker, 1; file reads 29 per ticket, 14 on the poll thread and 15 on the workers (rows 7 and 9). [guess, lead] The tripwire pins today's behaviour and is
    /// to be re-pinned, not deleted, by the fix of #258; what would settle it: the CTO ruling that the fix lands before this PR merges.
    private static final int TODAY_LISTINGS = 8;
    private static final int TODAY_FILE_READS = 174_000;
    private static final int TODAY_DIR_STATS = 48_000;

    private record Run(List<Poll> polls, String tail) {
        List<Double> wallMs() {
            return polls.stream().map(Poll::wallMs).toList();
        }
    }

    private static Run run(Path root, Path templateState, Path measuredState) throws Exception {
        var template = SettledTicketsFixture.template(root, templateState);
        var built = System.nanoTime();
        var counted = CountedPoll.over(root, measuredState, tickets -> SettledTicketsFixture.settle(template, tickets, 1000, TICKETS));
        var polls = new ArrayList<Poll>();

        for (var poll = 1; poll <= POLLS; poll++) {
            var done = counted.poll();

            polls.add(done);
            System.out.printf("SCAN-D poll=%d tickets=%d wallMs=%.1f cpuMs=%.1f syscr=%d %s%n", poll, TICKETS, done.wallMs(), done.cpuMs(), done.syscr(), done.counts().line());
        }
        try (var children = java.nio.file.Files.list(counted.tickets())) {
            assertThat(children.count()).as("nothing pruned: a settled ticket survives the poll's collector").isEqualTo(TICKETS);
        }
        return new Run(polls, "SCAN-D intervalMs=" + Backoff.PERIOD_MILLIS + " tenPercentMs=" + Backoff.PERIOD_MILLIS / 10 + " fillMs=" + (System.nanoTime() - built) / 1_000_000);
    }

    /// C-V2-TICKET-SCAN-2 (iii) tripwire, deterministic and not timed (the lead's reading of v259 finding 3 [guess]; what would settle it: the CTO). The poll that is timed is a real `pollOnce`: if what it asks of `tickets/`
    /// changes, today's numbers move and this goes red, so a change to what the timed poll does is noticed. The wall time of the same polls is printed (`SCAN-D poll=`) and not asserted.
    @Test
    void theTimedPollsOverSixThousandSettledTickets_areRealPollOnce_withTodaysCounts_wallTimeNotGated(@TempDir Path root, @TempDir Path templateState, @TempDir Path measuredState) throws Exception {
        var run = run(root, templateState, measuredState);

        System.out.println(run.tail());
        for (var poll : run.polls()) {
            assertThat(poll.counts().listings()).as("listings of tickets/ per timed poll").isEqualTo(TODAY_LISTINGS);
            assertThat(poll.counts().fileReads()).as("ticket-file reads per timed poll").isEqualTo(TODAY_FILE_READS);
            assertThat(poll.counts().dirStats()).as("attribute reads of ticket directories per timed poll").isEqualTo(TODAY_DIR_STATS);
        }
    }

    /// C-V2-TICKET-SCAN-2 (iii), the CUTOVER GATE (CTO): a quiet poll at 6k settled tickets takes at most 10% of the interval (`Backoff.PERIOD_MILLIS` 5000, so 500 ms) on c11.
    /// The steady poll is the median of polls 2-5 (the first warms the JIT and the page cache). The 500 ms is a figure for c11 and no other host: this test is run there, to open the cutover.
    @Test
    @Disabled("#258 C-V2-TICKET-SCAN-2 (iii): a quiet poll at 6k settled tickets costs over a second today (see the c11 run in the PR body); the fix is a poll that does not grow with the settled tickets; run on c11 to open the cutover")
    void aSteadyQuietPollAtSixThousandSettledTickets_takesAtMostTenPercentOfTheInterval(@TempDir Path root, @TempDir Path templateState, @TempDir Path measuredState) throws Exception {
        var steady = run(root, templateState, measuredState).wallMs().stream().skip(1).sorted().toList();
        var median = steady.get(steady.size() / 2);

        assertThat(median).as("steady quiet poll over %d settled tickets, ms (limit: 10%% of the %d ms interval)", TICKETS, Backoff.PERIOD_MILLIS).isLessThanOrEqualTo(Backoff.PERIOD_MILLIS / 10.0);
    }
}
