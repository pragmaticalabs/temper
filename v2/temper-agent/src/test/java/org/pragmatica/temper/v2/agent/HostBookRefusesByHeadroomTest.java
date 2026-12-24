package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.BookFixture.SEQ;
import static org.pragmatica.temper.v2.agent.WiredFixture.PLENTY;

/// LEVEL A, admission by `H` and by the `b` bound, through the production book (`HostBook`, the one `AgentMain` wires): a refused offer
/// is listed under `refused[]` and writes no `accept.json`; an accepted one writes exactly the record the decision resolved.
/// Fixture: Q = 10 GiB, A = 1 GiB, residue 1 GiB, so H = 8 GiB; MemTotal 16 GiB, so the `b` bound is 12 GiB.
class HostBookRefusesByHeadroomTest {
    private static final long BOUND = BookFixture.DEFAULT_MEM_TOTAL * 3 / 4;

    @Test
    void offerOneByteOverTheScoreBound_isRefusedAndNothingIsWritten(@TempDir Path root) {
        var writer = new WiredFixture.RecordingWriter();
        var refusals = Refusals.refusals(_ -> {});
        var host = WiredFixture.host(root, 40 * GIB, BookFixture.DEFAULT_MEM_TOTAL, WiredFixture.RESERVE, Option.none(), 0);
        var book = WiredFixture.book(host, FakeTickets.empty(), PLENTY, writer, refusals);

        assertThat(book.accept(BookFixture.offer("over00000000", BOUND + 1)).isSuccess()).isTrue();

        assertThat(refusals.listed()).containsExactly(Refused.refused(TicketId.fromWire("over00000000"), "budget-over-score-bound"));
        assertThat(writer.accepted).isEmpty();
    }

    @Test
    void offerExactlyAtTheScoreBound_isAcceptedWithThatBudget(@TempDir Path root) {
        var writer = new WiredFixture.RecordingWriter();
        var refusals = Refusals.refusals(_ -> {});
        var host = WiredFixture.host(root, 40 * GIB, BookFixture.DEFAULT_MEM_TOTAL, WiredFixture.RESERVE, Option.none(), 0);
        var book = WiredFixture.book(host, FakeTickets.empty(), PLENTY, writer, refusals);

        assertThat(book.accept(BookFixture.offer("edge00000000", BOUND)).isSuccess()).isTrue();

        assertThat(writer.accepted).containsExactly(AcceptRecord.acceptRecord(TicketId.fromWire("edge00000000"), SEQ, BOUND).withSpec(BookFixture.offer("edge00000000", BOUND).spec()).withSource(BookFixture.offer("edge00000000", BOUND).source()));
        assertThat(refusals.listed()).isEmpty();
    }

    @Test
    void offerThatDoesNotFitTheBookPlusItself_isRefusedOverHeadroom(@TempDir Path root) {
        var writer = new WiredFixture.RecordingWriter();
        var refusals = Refusals.refusals(_ -> {});
        var tickets = FakeTickets.empty().accepted("held00000000", 3, 5 * GIB);
        var book = WiredFixture.book(WiredFixture.quiet(root), tickets, PLENTY, writer, refusals);

        assertThat(book.accept(BookFixture.offer("tight0000000", 3 * GIB + 1)).isSuccess()).isTrue();
        assertThat(book.accept(BookFixture.offer("fits00000000", 3 * GIB)).isSuccess()).isTrue();

        assertThat(refusals.listed()).containsExactly(Refused.refused(TicketId.fromWire("tight0000000"), "over-headroom"));
        assertThat(writer.accepted).containsExactly(AcceptRecord.acceptRecord(TicketId.fromWire("fits00000000"), SEQ, 3 * GIB).withSpec(BookFixture.offer("fits00000000", 3 * GIB).spec()).withSource(BookFixture.offer("fits00000000", 3 * GIB).source()));
    }

    @Test
    void residueThatMakesHNegative_refusesEvenOneByte(@TempDir Path root) {
        var writer = new WiredFixture.RecordingWriter();
        var refusals = Refusals.refusals(_ -> {});
        var host = BookFixture.queuePinned(WiredFixture.quiet(root), 11 * GIB);
        var book = WiredFixture.book(host, FakeTickets.empty(), PLENTY, writer, refusals);

        assertThat(book.accept(BookFixture.offer("tiny00000000", 1)).isSuccess()).isTrue();

        assertThat(refusals.listed()).containsExactly(Refused.refused(TicketId.fromWire("tiny00000000"), "over-headroom"));
        assertThat(writer.accepted).isEmpty();
    }

    @Test
    void jobCgroupsNamedByTheBook_areSubtractedFromTheResidue(@TempDir Path root) {
        var writer = new WiredFixture.RecordingWriter();
        var refusals = Refusals.refusals(_ -> {});
        var tickets = FakeTickets.empty().accepted("run000000000", 3, GIB).granted("run000000000", GIB);
        var host = BookFixture.queuePinned(WiredFixture.quiet(root), 4 * GIB)
                              .cgroup(BookFixture.AGENT_CG.jobCgroup(TicketId.fromWire("run000000000")), 2 * GIB, FakeHost.stat(0, 0, 0, 0, 0));
        var book = WiredFixture.book(host, tickets, PLENTY, writer, refusals);

        assertThat(book.accept(BookFixture.offer("next00000000", 7 * GIB)).isSuccess()).isTrue();

        assertThat(writer.accepted).containsExactly(AcceptRecord.acceptRecord(TicketId.fromWire("next00000000"), SEQ, 7 * GIB).withSpec(BookFixture.offer("next00000000", 7 * GIB).spec()).withSource(BookFixture.offer("next00000000", 7 * GIB).source()));
    }
}
