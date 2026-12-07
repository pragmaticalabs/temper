package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.DiskTicketBytes;
import org.pragmatica.temper.v2.agent.adapter.DiskTickets;
import org.pragmatica.temper.v2.agent.adapter.Failures;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostBook;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.adapter.SealedHashes;
import org.pragmatica.temper.v2.agent.adapter.Unknowns;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostFiles;

import static org.assertj.core.api.Assertions.assertThat;

/// Is the agent's per-poll ticket listing bounded (the v1 defect: every probe scanned `queue/done`)? Measured over a real tickets directory
/// holding N cleaned tickets (an empty `tickets/<id>`, what a ticket is for seven days after its ack), with a counting `HostDirectory` under `DiskTickets`.
/// Derivation of the listings in ONE quiet poll (`PollLoop.pollOnce`), each a `DiskTickets.tickets()` = one `subdirectories(ticketsDir)` that also reads the
/// attributes of every child (`HostDirectories.named`): the poll source's snapshot lists three times (`Admission.standing`, `JobBook.jobBook`,
/// `SealedHashes.sealedHashes`: HostPollSource.java:130-132), `HostBook.reconcile` once (HostBook.java:115), `HostExtras.uploaded` once
/// (`SealedHashes`, HostExtras.java:99), `SealSweep.sweep` once (SealSweep.java:105; not driven here, its fakes are heavy): six. The five driven here are measured.
/// The reads per ticket per listing are measured too: the work of a poll is calls x entries, linear in N, with no bound but the retention.
class TicketListingGrowsWithTheTicketsDirectoryTest {
    private static final int MEASURED_LISTINGS = 5;

    private record Measure(int listings, int fileReads) {}

    private static Measure quietPoll(Path state, Path host, int tickets) throws IOException {
        var dir = Files.createDirectories(state.resolve("tickets"));

        for (var i = 0; i < tickets; i++) {
            Files.createDirectories(dir.resolve(String.format("q%011d", i)));
        }
        var listings = new AtomicInteger();
        var reads = new AtomicInteger();
        var real = HostDirectories.rootedDirectories(Path.of("/"));
        HostDirectory counting = path -> {
            listings.incrementAndGet();
            return real.subdirectories(path);
        };
        var disk = HostAdapters.rootedFiles(Path.of("/"));
        HostFiles counted = new HostFiles() {
            @Override
            public Result<Option<String>> find(String path) {
                reads.incrementAndGet();
                return disk.find(path);
            }

            @Override
            public Result<Boolean> present(String path) {
                reads.incrementAndGet();
                return disk.present(path);
            }
        };
        var files = DiskTickets.diskTickets(counting, counted, dir.toString());
        var store = BookStores.jsonStore(files);
        var bytes = DiskTicketBytes.diskTicketBytes(files, counted, Path.of("/"), dir.toString());
        var fake = WiredFixture.quiet(host);
        var source = WiredFixture.source(fake, store, bytes, Refusals.refusals(), Unknowns.unknowns(), Failures.failures());
        var book = HostBook.hostBook(fake.files(), store, BookFixture.AGENT, WiredFixture.PLENTY, WiredFixture.terms(), new WiredFixture.RecordingWriter(),
                                     Refusals.refusals(), Unknowns.unknowns(), alarm -> {});

        source.snapshot(9).unwrap();
        book.reconcile(List.of()).unwrap();
        SealedHashes.sealedHashes(bytes).unwrap();
        return new Measure(listings.get(), reads.get());
    }

    @Test
    void aQuietPoll_listsTheTicketsDirectoryOncePerCaller_andReadsEveryTicketEachTime(@TempDir Path state, @TempDir Path host, @TempDir Path state2, @TempDir Path host2) throws IOException {
        var small = quietPoll(state, host, 10);
        var large = quietPoll(state2, host2, 50);

        System.out.println("SCAN-A N=10 listings=" + small.listings() + " fileReads=" + small.fileReads());
        System.out.println("SCAN-A N=50 listings=" + large.listings() + " fileReads=" + large.fileReads());
        assertThat(small.listings()).as("listings of tickets/ per poll do not depend on N").isEqualTo(MEASURED_LISTINGS);
        assertThat(large.listings()).isEqualTo(MEASURED_LISTINGS);
        assertThat(small.fileReads()).as("file reads per poll grow with N").isPositive();
        assertThat(large.fileReads()).as("linear in N: five times the tickets, five times the reads").isEqualTo(small.fileReads() * 5);
    }

    /// The invariant #258 asks for (open question 2): the poll lists `tickets/` a bounded number of times, whatever N. [guess] The bound is ONE listing, #258's proposal; the CTO has not ruled the number.
    @Test
    @Disabled("#258: a quiet poll lists tickets/ five times today (six with SealSweep); the fix is one listing per poll, level B after cutover")
    void aQuietPoll_listsTheTicketsDirectoryAtMostOnce(@TempDir Path state, @TempDir Path host) throws IOException {
        assertThat(quietPoll(state, host, 10).listings()).as("listings of tickets/ per quiet poll").isLessThanOrEqualTo(1);
    }
}
