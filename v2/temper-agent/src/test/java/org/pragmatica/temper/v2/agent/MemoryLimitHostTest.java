package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.Overbooking;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.BookFixture.exclusive;
import static org.pragmatica.temper.v2.agent.BookFixture.offer;

/// The operator's memory limit, through the production loop, book and poll source: it lowers what the host reports and books, never raises it, and
/// a job that runs alone still fits. Fixture: H = 8 GiB.
class MemoryLimitHostTest {
    private static final String A = "a00000000000";
    private static final String B = "b00000000000";
    private static final long H = 8 * GIB;
    private static final long OWN_EPOCH = 1;

    private static final class Agent {
        private final FakeTickets tickets = FakeTickets.empty();
        private final SteppedClock clock = new SteppedClock(Instant.parse("2026-12-27T17:00:00Z"));
        private final List<String> journal = new ArrayList<>();
        private final List<PollBody> polls = new ArrayList<>();
        private final List<PollReply> replies = new ArrayList<>();
        private final WiredFixture.RecordingWriter writer = new WiredFixture.RecordingWriter();
        private final PollLoop loop;

        Agent(Path root) {
            var host = WiredFixture.quiet(root);
            var refusals = Refusals.refusals(journal::add);
            var overbooking = Overbooking.overbooking(clock);
            var calls = new EntryFixtures.Calls();

            loop = PollLoop.pollLoop(WiredFixture.source(host, tickets, refusals, overbooking), this::exchange,
                                     WiredFixture.book(host, tickets, writer, refusals, overbooking), EntryFixtures.extras(calls),
                                     new EntryFixtures.MemoryEpochs(calls, OWN_EPOCH), FaultHook.none());
        }

        private Result<PollReply> exchange(PollBody body) {
            polls.add(body);
            return success(replies.removeFirst());
        }

        Agent answered(Option<Long> limit, Offer... offers) {
            clock.advance(Duration.ofMinutes(2));
            replies.add(PollReply.answered(answer(limit, List.of(offers))));
            loop.pollOnce().unwrap();
            return this;
        }

        private static AnswerBody answer(Option<Long> limit, List<Offer> offers) {
            return new AnswerBody(9, Option.some(OWN_EPOCH), offers, List.of(), List.of(), List.of(), List.of(), limit, Option.none(), List.of());
        }

        long reported() {
            return polls.getLast().h();
        }
    }

    @Test
    void thePollReportsTheLimit_untilItIsTakenAway(@TempDir Path root) {
        var agent = new Agent(root).answered(Option.some(3 * GIB));

        assertThat(agent.reported()).as("no answer yet").isEqualTo(H);
        assertThat(agent.answered(Option.none()).reported()).isEqualTo(3 * GIB);
        assertThat(agent.answered(Option.none()).reported()).isEqualTo(H);
    }

    @Test
    void aLimitAboveWhatTheHostHas_raisesNothing(@TempDir Path root) {
        var agent = new Agent(root).answered(Option.some(100 * GIB)).answered(Option.none());

        assertThat(agent.reported()).isEqualTo(H);
    }

    @Test
    void theLimitHoldsForTheOffersOfItsOwnAnswer_toTheByte(@TempDir Path root) {
        var agent = new Agent(root).answered(Option.some(3 * GIB), offer(A, 3 * GIB + 1)).answered(Option.some(3 * GIB), offer(B, 3 * GIB));

        assertThat(agent.journal).singleElement().asString().contains(A + ": over-headroom");
        assertThat(agent.answered(Option.none()).polls.getLast().refused()).noneMatch(refused -> refused.id().equals(TicketId.fromWire(B)));
    }

    /// Sized by the whole `H` it would be refused at every offer.
    @Test
    void aJobThatRunsAlone_isTakenOnALimitedHost(@TempDir Path root) {
        var agent = new Agent(root).answered(Option.some(3 * GIB), exclusive(A));

        assertThat(agent.journal).isEmpty();
        assertThat(agent.writer.accepted).singleElement().satisfies(accepted -> assertThat(accepted.b()).isEqualTo(3 * GIB));
    }
}
