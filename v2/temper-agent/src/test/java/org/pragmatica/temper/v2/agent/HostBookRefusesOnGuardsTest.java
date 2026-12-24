package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.WiredFixture.ARC_CAP;
import static org.pragmatica.temper.v2.agent.WiredFixture.DISK_FLOOR;
import static org.pragmatica.temper.v2.agent.WiredFixture.PLENTY;
import static org.pragmatica.temper.v2.agent.WiredFixture.RESERVE;

/// LEVEL A, the ARC guard, the reserve guard and the disk guard through the production wiring: each failing input refuses the offer
/// (`H=0` for the memory guards, the refusal `disk-low` for the disk) and, for the two alarms, raises it to the journal sink; the input
/// one step inside the bound changes nothing.
class HostBookRefusesOnGuardsTest {
    private static final long PLENTY_BYTES = DISK_FLOOR * 100;
    private static final Refused OVER_HEADROOM = Refused.refused(TicketId.fromWire("o00000000000"), "over-headroom");

    private record Run(List<Refused> refused, int accepted, List<Alarm> alarms) {}

    private static Run offerOnce(FakeHost host, DiskProbe disk) {
        var writer = new WiredFixture.RecordingWriter();
        var refusals = Refusals.refusals(_ -> {});
        var raised = new ArrayList<Alarm>();
        var book = WiredFixture.book(host, FakeTickets.empty(), disk, writer, refusals);
        var source = WiredFixture.source(host, FakeTickets.empty(), disk, refusals, raised);

        assertThat(source.snapshot(1).isSuccess()).isTrue();
        assertThat(book.accept(BookFixture.offer("o00000000000", GIB)).isSuccess()).isTrue();
        return new Run(refusals.listed(), writer.accepted.size(), raised);
    }

    @Test
    void arcParameterZero_isUncappedAndRefusesWithTheAlarm(@TempDir Path root) {
        var run = offerOnce(WiredFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, RESERVE, Option.some(0L), 0),
                            PLENTY);

        assertThat(run.refused()).containsExactly(OVER_HEADROOM);
        assertThat(run.accepted()).isZero();
        assertThat(run.alarms()).contains(Alarm.ARC_UNCAPPED);
    }

    @Test
    void arcParameterOneByteAboveTheCap_isUncapped(@TempDir Path root) {
        var run = offerOnce(WiredFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, RESERVE, Option.some(ARC_CAP + 1), 0),
                            PLENTY);

        assertThat(run.refused()).containsExactly(OVER_HEADROOM);
        assertThat(run.alarms()).contains(Alarm.ARC_UNCAPPED);
    }

    @Test
    void arcParameterAtTheCap_isQuietAndAccepts(@TempDir Path root) {
        var run = offerOnce(WiredFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, RESERVE, Option.some(ARC_CAP), ARC_CAP),
                            PLENTY);

        assertThat(run.refused()).isEmpty();
        assertThat(run.accepted()).isEqualTo(1);
        assertThat(run.alarms()).isEmpty();
    }

    @Test
    void arcSizeAboveTheCap_growsThePinnedUnchargedAndRaisesReserveLow(@TempDir Path root) {
        var overshoot = 10 * 1024 * 1024L;
        var run = offerOnce(WiredFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, RESERVE + overshoot, Option.some(ARC_CAP),
                                              ARC_CAP + overshoot),
                            PLENTY);

        assertThat(run.refused()).containsExactly(OVER_HEADROOM);
        assertThat(run.alarms()).containsExactly(Alarm.RESERVE_LOW);
    }

    @Test
    void pinnedUnchargedAtOnePointZeroOneReserve_refusesAndRaisesReserveLow(@TempDir Path root) {
        var run = offerOnce(WiredFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, 1_034_240_000L, Option.none(), 0),
                            PLENTY);

        assertThat(run.refused()).containsExactly(OVER_HEADROOM);
        assertThat(run.accepted()).isZero();
        assertThat(run.alarms()).containsExactly(Alarm.RESERVE_LOW);
    }

    @Test
    void pinnedUnchargedExactlyAtTheReserve_isQuietAndAccepts(@TempDir Path root) {
        var run = offerOnce(WiredFixture.quiet(root), PLENTY);

        assertThat(run.refused()).isEmpty();
        assertThat(run.accepted()).isEqualTo(1);
        assertThat(run.alarms()).isEmpty();
    }

    @Test
    void diskFreeOneByteBelowTheFloor_refusesDiskLowAndRaisesNothing(@TempDir Path root) {
        var run = offerOnce(WiredFixture.quiet(root), FakeDisk.uniform(DISK_FLOOR - 1));

        assertThat(run.refused()).containsExactly(Refused.refused(TicketId.fromWire("o00000000000"), "disk-low"));
        assertThat(run.accepted()).isZero();
        assertThat(run.alarms()).isEmpty();
    }

    @Test
    void diskFreeExactlyAtTheFloor_accepts(@TempDir Path root) {
        var run = offerOnce(WiredFixture.quiet(root), FakeDisk.uniform(DISK_FLOOR));

        assertThat(run.refused()).isEmpty();
        assertThat(run.accepted()).isEqualTo(1);
    }

    @Test
    void diskLow_doesNotRefuseAnIdTheBookAlreadyAccepted(@TempDir Path root) {
        var writer = new WiredFixture.RecordingWriter();
        var refusals = Refusals.refusals(_ -> {});
        var tickets = FakeTickets.empty().accepted("o00000000000", BookFixture.SEQ, GIB);
        var book = WiredFixture.book(WiredFixture.quiet(root), tickets, FakeDisk.uniform(0L), writer, refusals);

        assertThat(book.accept(BookFixture.offer("o00000000000", GIB)).isSuccess()).isTrue();

        assertThat(refusals.listed()).isEmpty();
    }

    @Test
    void unreadableDiskProbe_refusesDiskLow_failClosed(@TempDir Path root) {
        var writer = new WiredFixture.RecordingWriter();
        var refusals = Refusals.refusals(_ -> {});
        var book = WiredFixture.book(WiredFixture.quiet(root), FakeTickets.empty(), FakeDisk.uniform(PLENTY_BYTES).freeFails(WiredFixture.WORKSPACE), writer, refusals);

        assertThat(book.accept(BookFixture.offer("o00000000000", GIB)).isSuccess()).isTrue();

        assertThat(writer.accepted).isEmpty();
        assertThat(refusals.listed()).containsExactly(Refused.refused(TicketId.fromWire("o00000000000"), "disk-low"));
    }

    /// Each refusal is a journal line with the counts since the start; one made while the reserve is low says so, so it is not read as a full host.
    @Test
    void theJournal_countsRefusalsByReason_andNamesTheOpenReserveAlarm(@TempDir Path low, @TempDir Path full) {
        var journal = new ArrayList<String>();
        var refusals = Refusals.refusals(journal::add);
        var writer = new WiredFixture.RecordingWriter();
        var closed = WiredFixture.book(WiredFixture.host(low, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, 1_034_240_000L, Option.none(), 0),
                                       FakeTickets.empty(), PLENTY, writer, refusals);
        var open = WiredFixture.book(WiredFixture.quiet(full), FakeTickets.empty(), PLENTY, writer, refusals);

        closed.accept(BookFixture.offer("o00000000000", GIB)).unwrap();
        closed.accept(BookFixture.offer("o00000000001", GIB)).unwrap();
        open.accept(BookFixture.offer("o00000000002", 10 * GIB)).unwrap();

        assertThat(journal).containsExactly("temper-agent refused o00000000000: over-headroom while closed [reserve-low]; since start {over-headroom while closed [reserve-low]=1}",
                                            "temper-agent refused o00000000001: over-headroom while closed [reserve-low]; since start {over-headroom while closed [reserve-low]=2}",
                                            "temper-agent refused o00000000002: over-headroom; since start {over-headroom=1, over-headroom while closed [reserve-low]=2}");
        assertThat(refusals.listed()).as("the controller is told the reason alone").extracting(Refused::reason).containsOnly("over-headroom");
    }
}
