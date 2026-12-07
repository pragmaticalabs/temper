package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.entry.Backoff;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// A MEASUREMENT, not a gate (#258): what one quiet poll costs when `tickets/` holds what the collector's bound leaves in it. The ruling's figure: seven days of
/// ~800 tickets is ~6,000 ticket directories. Each is a sealed, durable, uploaded and NOT-yet-acked ticket (the files `GcTickets` counts as unacknowledged), made by the production
/// seal of one ticket and copied with its id rewritten, so the files are what a real ticket holds. The poll is the production wiring's own (`AgentMain.run`, the `PollLoop` over its
/// own tickets, book and extras); the controller's answer is a recorded quiet one, so the cost is the agent's side of a poll. It prints wall time, the polling thread's CPU time and the
/// process's `read` syscalls (`/proc/self/io` `syscr`, Linux only: counts read(2) calls, not stat/open/getdents). It asserts only that the poll worked and that no ticket was pruned: it never fails on a slow host.
class TicketScanPollCostMeasureTest {
    private static final int TICKETS = 6_000;
    private static final int POLLS = 5;
    private static final TicketId TEMPLATE = SealFixture.TICKET;
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    private static long syscr() throws IOException {
        var io = Path.of("/proc/self/io");

        if (!Files.isReadable(io)) {
            return -1;
        }
        return Files.readAllLines(io).stream().filter(line -> line.startsWith("syscr:")).mapToLong(line -> Long.parseLong(line.substring(6).trim())).findFirst().orElse(-1);
    }

    private static void fill(Path from, Path to, int count) throws IOException {
        var texts = List.of(BookPaths.ACCEPT, BookPaths.GRANT, BookPaths.UNIT, BookPaths.SEALED);

        for (var i = 0; i < count; i++) {
            var id = String.format("t%011d", 1000 + i);
            var dir = Files.createDirectories(to.resolve(id));

            try (Stream<Path> files = Files.list(from)) {
                for (var file : files.toList()) {
                    var name = file.getFileName().toString();

                    if (texts.contains(name)) {
                        Files.writeString(dir.resolve(name), Files.readString(file, StandardCharsets.UTF_8).replace(TEMPLATE.value(), id), StandardCharsets.UTF_8);
                    } else {
                        Files.copy(file, dir.resolve(name));
                    }
                }
            }
        }
    }

    @Test
    void oneQuietPollOverSixThousandUnackedSealedTickets_isMeasured_notGated(@TempDir Path root, @TempDir Path templateState, @TempDir Path measuredState) throws Exception {
        var host = SealFixture.of(Files.createTempDirectory(root, "host"), ENDED);
        var template = new ProductionWiringFixture(templateState, host.runner(), host.root());
        var sealing = template.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet")), new ArrayList<>(), Collections.nCopies(3, ProductionWiringFixture.running(List.of(TEMPLATE))));

        template.started(TEMPLATE, host.windows().baseline().unwrap());
        sealing.pollOnce().unwrap();
        assertThat(template.has(TEMPLATE, BookPaths.DURABLE)).as("the template ticket is sealed by the production seal").isTrue();
        Files.writeString(template.ticket(TEMPLATE).resolve(UploadPaths.UPLOADED), "");

        var other = SealFixture.of(Files.createTempDirectory(root, "host2"), ENDED);
        var measured = new ProductionWiringFixture(measuredState, other.runner(), other.root());
        var tickets = Files.createDirectories(measured.state().resolve("tickets"));
        var built = System.nanoTime();

        fill(template.ticket(TEMPLATE), tickets, TICKETS);
        var recorded = new ArrayList<org.pragmatica.temper.v2.protocol.poll.PollBody>();
        var loop = measured.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet2")), recorded, Collections.nCopies(POLLS + 2, ProductionWiringFixture.running(List.of())));
        var threads = ManagementFactory.getThreadMXBean();
        var line = new StringBuilder();
        long recordBytes;

        try (Stream<Path> files = Files.list(template.ticket(TEMPLATE))) {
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
            line.append(String.format("SCAN-B poll=%d tickets=%d wallMs=%.1f cpuMs=%.1f syscr=%d%n", poll, TICKETS, wallMs, cpuMs, reads));
        }
        try (Stream<Path> children = Files.list(tickets)) {
            assertThat(children.count()).as("nothing pruned: an unacked ticket survives the poll's collector").isEqualTo(TICKETS);
        }
        System.out.print(line);
        System.out.println("SCAN-B intervalMs=" + Backoff.PERIOD_MILLIS + " tenPercentMs=" + Backoff.PERIOD_MILLIS / 10 + " bytesPerTicket=" + recordBytes
                           + " sealedInPollBody=" + (recorded.isEmpty() ? -1 : recorded.get(recorded.size() - 1).sealed().size()) + " fillMs=" + (System.nanoTime() - built) / 1_000_000);
    }
}
