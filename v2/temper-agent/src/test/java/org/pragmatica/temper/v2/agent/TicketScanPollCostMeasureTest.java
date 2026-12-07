package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.entry.Backoff;

import static org.assertj.core.api.Assertions.assertThat;

/// A MEASUREMENT (#258), gated only by the disabled cutover check below: what one quiet poll costs when `tickets/` holds what the collector's bound leaves in it. The ruling's figure: seven days of
/// ~800 tickets is ~6,000 ticket directories. Each is a sealed, durable, uploaded and NOT-yet-acked ticket (the files `GcTickets` counts as unacknowledged), made by the production
/// seal of one ticket and copied with its id rewritten, so the files are what a real ticket holds. The poll is the production wiring's own (`AgentMain.run`, the `PollLoop` over its
/// own tickets, book and extras); the controller's answer is a recorded quiet one, so the cost is the agent's side of a poll. It prints wall time, the polling thread's CPU time and the
/// process's `read` syscalls (`/proc/self/io` `syscr`, Linux only: counts read(2) calls, not stat/open/getdents). It asserts only that the poll worked and that no ticket was pruned: it never fails on a slow host.
class TicketScanPollCostMeasureTest {
    private static final int TICKETS = 6_000;
    private static final int POLLS = 5;
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    private static long syscr() throws IOException {
        var io = Path.of("/proc/self/io");

        if (!Files.isReadable(io)) {
            return -1;
        }
        return Files.readAllLines(io).stream().filter(line -> line.startsWith("syscr:")).mapToLong(line -> Long.parseLong(line.substring(6).trim())).findFirst().orElse(-1);
    }

    private record Run(List<Double> wallMs, String lines, String tail) {}

    private static Run run(Path root, Path templateState, Path measuredState) throws Exception {
        var template = SettledTicketsFixture.template(root, templateState);
        var other = SealFixture.of(Files.createTempDirectory(root, "host2"), ENDED);
        var measured = new ProductionWiringFixture(measuredState, other.runner(), other.root());
        var tickets = Files.createDirectories(measured.state().resolve("tickets"));
        var built = System.nanoTime();

        SettledTicketsFixture.settle(template, tickets, 1000, TICKETS);
        var recorded = new ArrayList<org.pragmatica.temper.v2.protocol.poll.PollBody>();
        var loop = measured.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet2")), recorded, Collections.nCopies(POLLS + 2, ProductionWiringFixture.running(List.of())));
        var threads = ManagementFactory.getThreadMXBean();
        var line = new StringBuilder();
        var walls = new ArrayList<Double>();
        long recordBytes;

        try (Stream<Path> files = Files.list(template)) {
            recordBytes = files.mapToLong(file -> file.toFile().length()).sum();
        }
        for (var poll = 1; poll <= POLLS; poll++) {
            var cpu0 = threads.getCurrentThreadCpuTime();
            var reads0 = syscr();
            var t0 = System.nanoTime();
            var result = loop.pollOnce();
            var wallMs = (System.nanoTime() - t0) / 1_000_000.0;
            var cpuMs = (threads.getCurrentThreadCpuTime() - cpu0) / 1_000_000.0;
            var reads = syscr() - reads0;

            assertThat(result.isSuccess()).as("poll " + poll + " succeeded").isTrue();
            walls.add(wallMs);
            line.append(String.format("SCAN-B poll=%d tickets=%d wallMs=%.1f cpuMs=%.1f syscr=%d%n", poll, TICKETS, wallMs, cpuMs, reads));
        }
        try (Stream<Path> children = Files.list(tickets)) {
            assertThat(children.count()).as("nothing pruned: an unacked ticket survives the poll's collector").isEqualTo(TICKETS);
        }
        var tail = "SCAN-B intervalMs=" + Backoff.PERIOD_MILLIS + " tenPercentMs=" + Backoff.PERIOD_MILLIS / 10 + " bytesPerTicket=" + recordBytes
                   + " sealedInPollBody=" + (recorded.isEmpty() ? -1 : recorded.get(recorded.size() - 1).sealed().size()) + " fillMs=" + (System.nanoTime() - built) / 1_000_000;

        return new Run(walls, line.toString(), tail);
    }

    @Test
    void oneQuietPollOverSixThousandUnackedSealedTickets_isMeasured_notGated(@TempDir Path root, @TempDir Path templateState, @TempDir Path measuredState) throws Exception {
        var run = run(root, templateState, measuredState);

        System.out.print(run.lines());
        System.out.println(run.tail());
    }

    /// C-V2-TICKET-SCAN-2 (iii), the CUTOVER GATE (CTO): a quiet poll at 6k settled tickets takes at most 10% of the interval (`Backoff.PERIOD_MILLIS` 5000, so 500 ms) on c11.
    /// The steady poll is the median of the polls after the first (the first warms the JIT and the page cache). The 500 ms is a figure for c11 and no other host: this test is run there, to open the cutover.
    @Test
    @Disabled("#258 C-V2-TICKET-SCAN-2 (iii): a quiet poll at 6k settled tickets costs 1.4 s today (28% of the interval); the fix is a poll that does not grow with the settled tickets; run on c11 to open the cutover")
    void aSteadyQuietPollAtSixThousandSettledTickets_takesAtMostTenPercentOfTheInterval(@TempDir Path root, @TempDir Path templateState, @TempDir Path measuredState) throws Exception {
        var steady = run(root, templateState, measuredState).wallMs().stream().skip(1).sorted().toList();
        var median = steady.get(steady.size() / 2);

        assertThat(median).as("steady quiet poll over %d settled tickets, ms (limit: 10%% of the %d ms interval)", TICKETS, Backoff.PERIOD_MILLIS).isLessThanOrEqualTo(Backoff.PERIOD_MILLIS / 10.0);
    }
}
