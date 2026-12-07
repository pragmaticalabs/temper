package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.pragmatica.temper.v2.agent.CountingFileSystem.Access;
import org.pragmatica.temper.v2.agent.CountingFileSystem.Kind;
import org.pragmatica.temper.v2.agent.CountingFileSystem.Tape;
import org.pragmatica.temper.v2.agent.entry.PollLoop;

import static org.assertj.core.api.Assertions.assertThat;

/// ONE real `PollLoop.pollOnce` over the production wiring, with every thing it asks of the file system under `tickets/` counted (C-V2-TICKET-SCAN-2). The wiring is the one `AgentMain.run` builds (`ProductionWiringFixture`: the book,
/// the sweep, the sealer, the extras with their upload and collection workers, the ticket store and the ticket bytes are `AgentMain`'s own), rooted at a `CountingFileSystem` view of a real host directory, so a read or a
/// listing is counted whichever object asks for it: the poll source's snapshot, the book's reconcile, `SealSweep`, `HostExtras.uploaded`, the ack handler's `cleaning`, and the two background workers the poll hands work to
/// (`GcWorker`, `UploadWorker`: threads named `temper-agent-*`). The poll's own source is the fixtures' over the production ticket store and bytes (`ProductionWiringFixture.loopSending`: the guards read a fake host); the controller's
/// answer is a recorded quiet one.
/// THE WORKERS: the poll hands them work and returns; their reads are counted in the same `Counts` (the work is the poll's, whichever thread does it) after `poll()` waits for them to go idle: no event of any `temper-agent-*`
/// thread that asked something of the tape for three samples 100 ms apart, and every such thread parked. The wait is outside the timed span. A worker that was handed work and has not asked anything yet is not seen by
/// the wait [guess: the first sample comes 100 ms after the poll returned, long enough for a handed task to start; what would settle it: a count that differs between two runs at the same N].
final class CountedPoll {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);
    private static final int MAX_POLLS = 8;
    private static final long IDLE_DEADLINE_NANOS = 300_000_000_000L;

    interface Population {
        void into(Path tickets) throws IOException;
    }

    /// What one poll asked of `tickets/`: the listings of the directory itself, the reads below it (an open, a stat or a listing of anything at depth 2 and below, or a listing of a ticket's directory),
    /// and the attribute reads of the ticket directories themselves (`dirStats`: what each listing also does per child). `worker*` are the parts the background workers did.
    record Counts(int listings, int workerListings, int fileReads, int workerFileReads, int dirStats, List<String> readPaths) {
        static Counts of(Tape tape, List<Access> accesses) {
            var listings = 0;
            var workerListings = 0;
            var reads = 0;
            var workerReads = 0;
            var dirStats = 0;
            var paths = new ArrayList<String>();

            for (var access : accesses) {
                var depth = tape.depth(access.path());

                if (depth == 0 && access.kind() == Kind.LIST) {
                    listings++;
                    workerListings += access.worker() ? 1 : 0;
                } else if (depth == 1 && access.kind() == Kind.STAT) {
                    dirStats++;
                } else if (depth >= 1) {
                    reads++;
                    workerReads += access.worker() ? 1 : 0;
                    paths.add(access.path());
                }
            }
            return new Counts(listings, workerListings, reads, workerReads, dirStats, List.copyOf(paths));
        }

        String line() {
            return "listings=" + listings + " (workers " + workerListings + ") fileReads=" + fileReads + " (workers " + workerFileReads + ") dirStats=" + dirStats;
        }
    }

    /// `wallMs` and `cpuMs` span the `pollOnce` call only (the poll thread's CPU), `syscr` the process's `read` syscalls in that span (`/proc/self/io`, Linux only, -1 elsewhere: read(2) calls, not stat/open/getdents; the workers' reads are in it).
    record Poll(Counts counts, double wallMs, double cpuMs, long syscr) {}

    private final Tape tape;
    private final PollLoop loop;
    private final Path tickets;

    private CountedPoll(Tape tape, PollLoop loop, Path tickets) {
        this.tape = tape;
        this.loop = loop;
        this.tickets = tickets;
    }

    /// The production wiring over a fresh host whose `tickets/` holds what `population` makes (written straight to the disk, not counted).
    static CountedPoll over(Path root, Path state, Population population) throws IOException {
        var other = SealFixture.of(Files.createTempDirectory(root, "host2"), ENDED);
        var tickets = other.root().resolve("state").resolve("tickets");
        var tape = new Tape(tickets);
        var wiring = new ProductionWiringFixture(state, other.runner(), CountingFileSystem.wrap(other.root(), tape));

        Files.createDirectories(tickets);
        population.into(tickets);
        var loop = wiring.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet")), new ArrayList<>(), Collections.nCopies(MAX_POLLS, ProductionWiringFixture.running(List.of())));

        return new CountedPoll(tape, loop, tickets);
    }

    Path tickets() {
        return tickets;
    }

    /// One `pollOnce`, timed, then the workers it handed work to drained; what was asked of `tickets/` meanwhile.
    Poll poll() {
        var mark = tape.size();
        var threads = ManagementFactory.getThreadMXBean();
        var cpu0 = threads.getCurrentThreadCpuTime();
        var reads0 = syscr();
        var t0 = System.nanoTime();
        var result = loop.pollOnce();
        var wallMs = (System.nanoTime() - t0) / 1_000_000.0;
        var cpuMs = (threads.getCurrentThreadCpuTime() - cpu0) / 1_000_000.0;
        var reads = syscr() - reads0;

        assertThat(result.isSuccess()).as("the poll succeeded").isTrue();
        idle();
        return new Poll(Counts.of(tape, tape.since(mark)), wallMs, cpuMs, reads);
    }

    private static long syscr() {
        var io = Path.of("/proc/self/io");

        try {
            return Files.isReadable(io)
                   ? Files.readAllLines(io).stream().filter(line -> line.startsWith("syscr:")).mapToLong(line -> Long.parseLong(line.substring(6).trim())).findFirst().orElse(-1)
                   : -1;
        } catch (IOException e) {
            return -1;
        }
    }

    private void idle() {
        var deadline = System.nanoTime() + IDLE_DEADLINE_NANOS;
        var last = -1;
        var stable = 0;

        while (stable < 3) {
            pause();
            var now = tape.workerSize();

            stable = now == last && tape.workersIdle() ? stable + 1 : 0;
            last = now;
            assertThat(System.nanoTime()).as("the background workers went idle").isLessThan(deadline);
        }
    }

    private static void pause() {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
