package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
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

    private record Measure(int listings, int fileReads, List<String> readPaths) {}

    private interface Population {
        void into(Path tickets) throws IOException;
    }

    private static Measure quietPoll(Path state, Path host, int tickets) throws IOException {
        return quietPoll(state, host, dir -> {
            for (var i = 0; i < tickets; i++) {
                Files.createDirectories(dir.resolve(String.format("q%011d", i)));
            }
        });
    }

    private static Measure quietPoll(Path state, Path host, Population population) throws IOException {
        var dir = Files.createDirectories(state.resolve("tickets"));

        population.into(dir);
        var listings = new AtomicInteger();
        var reads = new AtomicInteger();
        var paths = Collections.synchronizedList(new ArrayList<String>());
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
                paths.add(path);
                return disk.find(path);
            }

            @Override
            public Result<Boolean> present(String path) {
                reads.incrementAndGet();
                paths.add(path);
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
        return new Measure(listings.get(), reads.get(), List.copyOf(paths));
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

    /// C-V2-TICKET-SCAN-2 (ii) (CTO): a quiet poll lists `tickets/` at most once. [guess] The bound is ONE listing, #258's proposal, which the CTO's ruling took.
    @Test
    @Disabled("#258 C-V2-TICKET-SCAN-2 (ii): a quiet poll lists tickets/ five times today (six with SealSweep); the fix is at most one listing per poll, level B, before cutover")
    void aQuietPoll_listsTheTicketsDirectoryAtMostOnce(@TempDir Path state, @TempDir Path host) throws IOException {
        assertThat(quietPoll(state, host, 10).listings()).as("listings of tickets/ per quiet poll (C-V2-TICKET-SCAN-2 (ii))").isLessThanOrEqualTo(1);
    }

    private static String idOf(String path) {
        var parts = path.split("/");

        return parts[parts.length - 2];
    }

    /// C-V2-TICKET-SCAN-2 (i) and its failing input (CTO). The work of a quiet poll does not grow with the number of SETTLED tickets (sealed, durable, uploaded: `SettledTicketsFixture`).
    /// CTO C-V2-TICKET-SCAN-2 confirmed: "equal" means the TOTAL ticket-file reads per quiet poll are the same number at N=10 and at N=6000, not the same count per ticket: today that total grows by 6 counted reads per ticket (60 at N=10, 36000 at N=6000).
    /// FAILING INPUT: 6000 settled tickets plus ONE new (accepted) one. The poll must read the new one and must not read any of the 6000. The reads counted are `HostFiles.find` and `present`
    /// under `DiskTickets`/`DiskTicketBytes` (each byte read of a record is preceded by a counted `present`); the single listing of tickets/ is not counted (that is (ii)).
    @Test
    @Disabled("#258 C-V2-TICKET-SCAN-2 (i): a quiet poll reads every settled ticket's files, 6 counted reads per ticket today, so reads grow with N; the fix is a poll that skips settled tickets, level B, before cutover")
    void aQuietPoll_readsAsManyTicketFilesAtSixThousandSettledAsAtTen_andOnlyTheNewOneOfSixThousandAndOne(@TempDir Path root, @TempDir Path templateState, @TempDir Path stateA, @TempDir Path hostA, @TempDir Path stateB,
                                                                                                            @TempDir Path hostB, @TempDir Path stateC, @TempDir Path hostC) throws Exception {
        var template = SettledTicketsFixture.template(root, templateState);
        var ten = quietPoll(stateA, hostA, dir -> SettledTicketsFixture.settle(template, dir, 1000, 10));
        var six = quietPoll(stateB, hostB, dir -> SettledTicketsFixture.settle(template, dir, 1000, 6000));
        var settled = new HashSet<String>();
        var fresh = new ArrayList<String>();
        var sixPlusOne = quietPoll(stateC, hostC, dir -> {
            settled.addAll(SettledTicketsFixture.settle(template, dir, 1000, 6000));
            fresh.add(SettledTicketsFixture.accepted(template, dir, 999_999));
        });
        var settledRead = sixPlusOne.readPaths().stream().filter(path -> settled.contains(idOf(path))).count();

        System.out.println("SCAN-2 (i) N=10 fileReads=" + ten.fileReads() + " N=6000 fileReads=" + six.fileReads() + " N=6001 reads of settled=" + settledRead);
        assertThat(six.fileReads()).as("ticket-file reads per quiet poll: N=6000 settled equals N=10 settled (C-V2-TICKET-SCAN-2 (i))").isEqualTo(ten.fileReads());
        assertThat(sixPlusOne.readPaths()).as("the new ticket is read").anyMatch(path -> idOf(path).equals(fresh.getFirst()));
        assertThat(settledRead).as("reads of the 6000 settled tickets in a poll over 6000 settled plus one new (C-V2-TICKET-SCAN-2 failing input)").isZero();
    }
}
