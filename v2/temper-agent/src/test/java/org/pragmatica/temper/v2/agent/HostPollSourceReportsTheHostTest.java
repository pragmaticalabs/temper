package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.DriftSource;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.WiredFixture.PLENTY;

/// The poll body of the production source (`HostPollSource`) states what the host and the book say now: `H`, `free = H - book`,
/// `pinned_residue`, the guards' two figures, the three partitions, the terms hash, `accepted[]` from the book's `accept.json` files,
/// `refused[]` from this process's refusals, and a guard alarm in `localAlarms`.
/// Fixture: Q = 10 GiB, A = 1 GiB, residue 1 GiB (H = 8 GiB), a book of 2 GiB, user.slice 3 GiB, system.slice 4 GiB.
class HostPollSourceReportsTheHostTest {
    private static FakeHost withSlices(FakeHost host) {
        return host.cgroup(Cgroups.LOGIN, 3 * GIB, FakeHost.stat(0, 0, 0, 0, 0))
                   .cgroup(Cgroups.STANDING, 4 * GIB, FakeHost.stat(0, 0, 0, 0, 0));
    }

    private static PollBody poll(FakeHost host, FakeTickets tickets, Refusals refusals, List<org.pragmatica.temper.v2.agent.guard.Alarm> raised) {
        return WiredFixture.source(host, tickets, PLENTY, refusals, raised).snapshot(9).unwrap();
    }

    @Test
    void quietHost_reportsHFreeResidueGuardsPartitionsAndTheBook(@TempDir Path root) {
        var refusals = Refusals.refusals(_ -> {});
        refusals.record(Refused.refused(TicketId.fromWire("no0000000000"), "over-headroom"));
        var tickets = FakeTickets.empty().accepted("a00000000000", 5, 2 * GIB);

        var body = poll(withSlices(WiredFixture.quiet(root)), tickets, refusals, new ArrayList<>());

        assertThat(body.epoch()).isEqualTo(9);
        assertThat(body.termsSha256()).isEqualTo(WiredFixture.SHA256);
        assertThat(body.h()).isEqualTo(8 * GIB);
        assertThat(body.free()).isEqualTo(6 * GIB);
        assertThat(body.pinnedResidue()).isEqualTo(GIB);
        assertThat(body.reserveUsed()).isEqualTo(WiredFixture.RESERVE);
        assertThat(body.diskFree()).isEqualTo(WiredFixture.DISK_FLOOR * 100);
        assertThat(body.partitions()).isEqualTo(PollBody.Partitions.partitions(2 * GIB, 3 * GIB, 4 * GIB));
        assertThat(body.accepted()).containsExactly(Accepted.accepted(TicketId.fromWire("a00000000000"), 5));
        assertThat(body.refused()).containsExactly(Refused.refused(TicketId.fromWire("no0000000000"), "over-headroom"));
        assertThat(body.localAlarms()).isEmpty();
    }

    @Test
    void residueThatMakesHNegative_isReportedAsZeroAndFreeIsWhatTheBookLacks(@TempDir Path root) {
        var host = withSlices(BookFixture.queuePinned(WiredFixture.quiet(root), 11 * GIB));
        var tickets = FakeTickets.empty().accepted("a00000000000", 5, 2 * GIB);

        var body = poll(host, tickets, Refusals.refusals(_ -> {}), new ArrayList<>());

        assertThat(body.h()).isZero();
        assertThat(body.free()).isEqualTo(-2 * GIB);
        assertThat(body.pinnedResidue()).isEqualTo(10 * GIB);
    }

    @Test
    void anOpenGuardAlarm_reportsHZeroListsTheAlarmAndRaisesItToTheSink(@TempDir Path root) {
        var host = withSlices(WiredFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, 1_034_240_000L, Option.none(), 0));
        var raised = new ArrayList<org.pragmatica.temper.v2.agent.guard.Alarm>();

        var body = poll(host, FakeTickets.empty().accepted("a00000000000", 5, 2 * GIB), Refusals.refusals(_ -> {}), raised);

        assertThat(body.h()).isZero();
        assertThat(body.free()).isEqualTo(-2 * GIB);
        assertThat(body.localAlarms()).containsExactly("reserve-low");
        assertThat(raised).containsExactly(org.pragmatica.temper.v2.agent.guard.Alarm.RESERVE_LOW);
    }

    /// #551: reclaimable slab above the whole reserve, on an idle host, leaves the offered headroom as it is.
    @Test
    void idleReclaimableCacheAboveTheReserve_leavesHAsItIs(@TempDir Path root) {
        var total = BookFixture.DEFAULT_MEM_TOTAL;
        var cache = 2 * WiredFixture.RESERVE;
        var host = withSlices(WiredFixture.quiet(root)).file(HostPath.MEMINFO.path(),
                                                             "MemTotal: " + total / 1024 + " kB\nMemFree: "
                                                             + (total - WiredFixture.CHARGED - WiredFixture.RESERVE - cache) / 1024
                                                             + " kB\nKReclaimable: " + (WiredFixture.SLAB + cache) / 1024 + " kB\n");

        var body = poll(host, FakeTickets.empty(), Refusals.refusals(_ -> {}), new ArrayList<>());

        assertThat(body.h()).isEqualTo(8 * GIB);
        assertThat(body.free()).isEqualTo(8 * GIB);
        assertThat(body.localAlarms()).isEmpty();
    }

    /// temper#582: at the slice's limit the kernel kills a process while such memory is still there, so it is shown before it is large. It says
    /// nothing about the next job, so the host goes on offering: the figure is the slice's alone, not a guard's.
    @Test
    void kernelMemoryOfTheSlice_isAnAlarmFromTwoGib_andTheHostGoesOnOffering(@TempDir Path root) {
        var below = poll(withSlab(root, 2 * GIB - (1L << 20)), FakeTickets.empty(), Refusals.refusals(_ -> {}), new ArrayList<>());
        var at = poll(withSlab(root, 2 * GIB), FakeTickets.empty(), Refusals.refusals(_ -> {}), new ArrayList<>());

        assertThat(below.localAlarms()).as("2047 MiB").isEmpty();
        assertThat(at.localAlarms()).as("2048 MiB").containsExactly("slab-high: 2048 MiB of kernel memory in temper.slice");
        assertThat(at.h()).as("the headroom is what it was").isEqualTo(below.h()).isPositive();
    }

    /// The pinned bytes stay as they are: the slab is on top of them, and `pinned` leaves it out.
    private static FakeHost withSlab(Path root, long slab) {
        return withSlices(WiredFixture.quiet(root)).cgroup(Cgroups.QUEUE, 2 * GIB + slab, FakeHost.stat(0, 0, 0, 0, slab));
    }

    @Test
    void anUnreadableHostInput_sendsNoPoll(@TempDir Path root) {
        var host = withSlices(WiredFixture.quiet(root)).unreadable(org.pragmatica.temper.v2.agent.seam.HostPath.MEMINFO.path());

        assertThat(WiredFixture.source(host, FakeTickets.empty(), PLENTY, Refusals.refusals(_ -> {}), new ArrayList<>()).snapshot(1).isFailure()).isTrue();
    }

    @Test
    void aDriftedHost_reportsHZeroAndListsPartitionDrift(@TempDir Path root) {
        var drifted = (DriftSource) () -> success(DriftReading.driftReading(List.of("system.slice memory.max"), List.of()));
        var tickets = FakeTickets.empty().accepted("a00000000000", 5, 2 * GIB);

        var body = WiredFixture.source(withSlices(WiredFixture.quiet(root)), tickets, PLENTY, Refusals.refusals(_ -> {}), drifted, new ArrayList<>()).snapshot(9).unwrap();

        assertThat(body.h()).isZero();
        assertThat(body.localAlarms()).containsExactly("partition-drift", "drift: system.slice memory.max");
    }

    @Test
    void aHostWithManyDifferences_listsThreeAndCountsTheRest_eachWithinTheAlarmWidth(@TempDir Path root) {
        var long1 = "x".repeat(300);
        var drifted = (DriftSource) () -> success(DriftReading.driftReading(List.of("one\nline", long1, "three", "four", "five"), List.of()));

        var body = WiredFixture.source(withSlices(WiredFixture.quiet(root)), FakeTickets.empty(), PLENTY, Refusals.refusals(_ -> {}), drifted, new ArrayList<>()).snapshot(9).unwrap();

        assertThat(body.localAlarms()).containsExactly("partition-drift",
                                                       "drift: one line",
                                                       "drift: " + "x".repeat(193),
                                                       "drift: three",
                                                       "drift: 2 more in the agent's journal");
    }

    @Test
    void aForeignChildOfTheQueue_isListedAndLeavesHAlone(@TempDir Path root) {
        var foreign = (DriftSource) () -> success(DriftReading.driftReading(List.of(), List.of("stray.service")));

        var body = WiredFixture.source(withSlices(WiredFixture.quiet(root)), FakeTickets.empty(), PLENTY, Refusals.refusals(_ -> {}), foreign, new ArrayList<>()).snapshot(9).unwrap();

        assertThat(body.h()).isEqualTo(8 * GIB);
        assertThat(body.localAlarms()).containsExactly("foreign-in-queue");
    }

    @Test
    void aDriftReadThatCannotBeMade_reportsHZeroAndListsPartitionDrift(@TempDir Path root) {
        var broken = (DriftSource) () -> Causes.cause("the manager pid could not be read").result();

        var poll = WiredFixture.source(withSlices(WiredFixture.quiet(root)), FakeTickets.empty(), PLENTY, Refusals.refusals(_ -> {}), broken, new ArrayList<>()).snapshot(1);

        assertThat(poll.isSuccess()).as("a drift read that cannot be made still polls, offering H=0").isTrue();
        assertThat(poll.unwrap().h()).isZero();
        assertThat(poll.unwrap().localAlarms()).containsExactly("partition-drift", "drift: drift read failed: the manager pid could not be read");
    }
}
