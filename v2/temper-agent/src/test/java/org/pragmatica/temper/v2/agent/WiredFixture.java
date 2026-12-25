package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.AgentTerms;
import org.pragmatica.temper.v2.agent.adapter.ImageGate;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.BookWriter;
import org.pragmatica.temper.v2.agent.adapter.DriftSource;
import org.pragmatica.temper.v2.agent.adapter.HostBook;
import org.pragmatica.temper.v2.agent.adapter.HostMirrors;
import org.pragmatica.temper.v2.agent.adapter.HostPollSource;
import org.pragmatica.temper.v2.agent.adapter.Restarts;
import org.pragmatica.temper.v2.agent.adapter.MirrorCare;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.adapter.Failures;
import org.pragmatica.temper.v2.agent.adapter.HostClock;
import org.pragmatica.temper.v2.agent.adapter.Overbooking;
import org.pragmatica.temper.v2.agent.adapter.Unknowns;
import org.pragmatica.temper.v2.agent.adapter.TermsSource;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.guard.GuardTerms;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// The production wiring over a fake host: `HostBook` and `HostPollSource` built the way `AgentMain` builds them, over the AD3 fixture
/// (`BookFixture`) with the guard files added. The root cgroup charges 6 GiB (anon 4, file 1, kernel 0.5, sock 0.5) and its slab_reclaimable
/// equals meminfo `KReclaimable`, so `pinned_uncharged` is `MemTotal - MemFree - 6 GiB - min(arc size, arc_cap)` and `unchargedHost` sets
/// `MemFree` to make it a chosen number.
final class WiredFixture {
    static final long ARC_CAP = 4 * GIB;
    static final long RESERVE = 1_024_000_000L;
    static final long DISK_FLOOR = 10_000_000L;
    static final long CHARGED = 6 * GIB;
    static final long SLAB = 1_048_576L;
    static final String WORKSPACE = "/work";
    static final String SHA256 = "f".repeat(64);
    static final DiskProbe PLENTY = FakeDisk.uniform(DISK_FLOOR * 100);

    private WiredFixture() {}

    /// Q = `queueMax`, MemTotal = `memTotal`, `pinnedUncharged` bytes (a multiple of 1024) and the ARC `arcSize` (`none`: no ZFS).
    static FakeHost host(Path root, long queueMax, long memTotal, long pinnedUncharged, Option<Long> arcParameter, long arcSize) {
        var arc = arcParameter.map(_ -> Math.min(arcSize, ARC_CAP)).or(0L);
        var memFree = memTotal - CHARGED - arc - pinnedUncharged;
        var host = BookFixture.host(root, queueMax, memTotal, Map.of())
                              .file(HostPath.MEMINFO.path(),
                                    "MemTotal:       " + memTotal / 1024 + " kB\nMemFree:        " + memFree / 1024
                                    + " kB\nKReclaimable:   " + SLAB / 1024 + " kB\n")
                              .file(HostPath.ROOT_MEMORY_STAT.path(),
                                    "anon " + 4 * GIB + "\nfile " + GIB + "\nkernel " + GIB / 2 + "\nsock " + GIB / 2
                                    + "\nslab_reclaimable " + SLAB + "\n");
        arcParameter.onPresent(parameter -> GuardFixture.zfs(host, parameter + "", arcSize));
        return host;
    }

    /// The default host: Q = 10 GiB (H = 8 GiB), MemTotal 16 GiB (bound 12 GiB), no ZFS, `pinned_uncharged` at the reserve.
    static FakeHost quiet(Path root) {
        return host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, RESERVE, Option.none(), 0);
    }

    static TermsSource terms() {
        return () -> success(AgentTerms.agentTerms(BookFixture.A,
                                                   GuardTerms.guardTerms(ARC_CAP, RESERVE, Option.some(0L), DISK_FLOOR, WORKSPACE, GuardFixture.EXTRA_ROOTS).unwrap(),
                                                   SHA256));
    }

    static HostBook book(FakeHost host, FakeTickets tickets, DiskProbe disk, RecordingWriter writer, Refusals refusals) {
        return HostBook.hostBook(host.files(), BookStores.jsonStore(tickets), BookFixture.AGENT_CG, disk, terms(), writer, refusals, Unknowns.unknowns(), Overbooking.overbooking(HostClock.system()), alarm -> {}, ImageGate.unguarded());
    }

    /// The production book of an agent whose poll source is `source(host, tickets, refusals, overbooking)`: both read the one `Overbooking`.
    static HostBook book(FakeHost host, FakeTickets tickets, RecordingWriter writer, Refusals refusals, Overbooking overbooking) {
        return HostBook.hostBook(host.files(), BookStores.jsonStore(tickets), BookFixture.AGENT_CG, PLENTY, terms(), writer, refusals, Unknowns.unknowns(), overbooking, alarm -> {}, ImageGate.unguarded());
    }

    static HostPollSource source(FakeHost host, FakeTickets tickets, Refusals refusals, Overbooking overbooking) {
        return HostPollSource.hostPollSource(host.files(), BookStores.jsonStore(tickets), tickets, BookFixture.AGENT_CG, PLENTY, terms(), refusals, Unknowns.unknowns(), overbooking, Failures.failures(), quietRestarts(), quietDrift(), alarm -> {}, ImageGate.unguarded(), noMirrors());
    }

    /// The production poll source over a store the caller built (a real ticket directory), quiet guards and drift.
    static HostPollSource source(FakeHost host, TicketStore store, TicketBytes bytes, Refusals refusals, Unknowns unknowns, Failures failures) {
        return HostPollSource.hostPollSource(host.files(), store, bytes, BookFixture.AGENT_CG, PLENTY, terms(), refusals, unknowns, Overbooking.overbooking(HostClock.system()), failures, quietRestarts(), quietDrift(), alarm -> {}, ImageGate.unguarded(), noMirrors());
    }

    static HostPollSource source(FakeHost host, FakeTickets tickets, DiskProbe disk, Refusals refusals, List<Alarm> raised) {
        return source(host, tickets, disk, refusals, quietDrift(), raised);
    }

    static HostPollSource source(FakeHost host, FakeTickets tickets, DiskProbe disk, Refusals refusals, DriftSource drift, List<Alarm> raised) {
        return HostPollSource.hostPollSource(host.files(), BookStores.jsonStore(tickets), tickets, BookFixture.AGENT_CG, disk, terms(), refusals, Unknowns.unknowns(), Overbooking.overbooking(HostClock.system()), Failures.failures(), quietRestarts(), drift, raised::add, ImageGate.unguarded(), noMirrors());
    }

    /// The production poll source over a quiet host, with the start log the caller gives.
    static HostPollSource source(FakeHost host, Restarts restarts) {
        var tickets = FakeTickets.empty();

        return HostPollSource.hostPollSource(host.files(), BookStores.jsonStore(tickets), tickets, BookFixture.AGENT_CG, PLENTY, terms(), Refusals.refusals(_ -> {}), Unknowns.unknowns(), Overbooking.overbooking(HostClock.system()), Failures.failures(), restarts, quietDrift(), alarm -> {}, ImageGate.unguarded(), noMirrors());
    }

    /// The production poll source over a quiet host that holds the mirrors the caller gives.
    static HostPollSource source(FakeHost host, HostMirrors mirrors, List<Alarm> raised) {
        var tickets = FakeTickets.empty();

        return HostPollSource.hostPollSource(host.files(), BookStores.jsonStore(tickets), tickets, BookFixture.AGENT_CG, PLENTY, terms(), Refusals.refusals(_ -> {}), Unknowns.unknowns(), Overbooking.overbooking(HostClock.system()), Failures.failures(), quietRestarts(), quietDrift(), raised::add, ImageGate.unguarded(), mirrors);
    }

    /// A host with no mirror directory: the poll names none.
    static HostMirrors noMirrors() {
        return HostMirrors.hostMirrors(path -> HostError.Absent.absent(path).result(), "/mirror", MirrorCare.untouched());
    }

    /// The start log of an agent that has started once, long ago: no storm.
    static Restarts quietRestarts() {
        return Restarts.restarts(List.of(), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    }

    /// A drift guard that finds the host as its terms say.
    static DriftSource quietDrift() {
        return () -> success(DriftReading.driftReading(List.of(), List.of()));
    }

    /// The `accept.json` records the book handed to its writer.
    static class RecordingWriter implements BookWriter {
        final List<AcceptRecord> accepted = new ArrayList<>();

        @Override
        public Result<Unit> accept(AcceptRecord record) {
            accepted.add(record);
            return success(unit());
        }

        @Override
        public Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq) {
            return success(Option.none());
        }

        @Override
        public Result<Unit> start(TicketId id) {
            return success(unit());
        }

        @Override
        public Result<Unit> revoke(TicketId id) {
            return success(unit());
        }

        @Override
        public Result<Unit> discardOlderThan(long epoch) {
            return success(unit());
        }

        @Override
        public Result<Unit> retire() {
            return success(unit());
        }

        @Override
        public Result<Unit> sealEnded(long epoch) {
            return success(unit());
        }
    }
}
