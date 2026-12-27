package org.pragmatica.temper.v2.agent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.Overbooking;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.BookFixture.exclusive;
import static org.pragmatica.temper.v2.agent.BookFixture.offer;
import static org.pragmatica.temper.v2.agent.BookFixture.reoffer;

/// temper#624, through the production loop, book and poll source: one more small job beside the book. Its room is
/// `max(0, min(6 GiB, MemAvailable - 6 GiB - unstarted))`, none on a busy or closed host, and a slot job is not in `H - book`.
/// Fixture: H = 8 GiB.
class SmallSlotHostTest {
    private static final String A = "a00000000000";
    private static final String B = "b00000000000";
    private static final String C = "c00000000000";
    private static final String D = "d00000000000";
    private static final long PLENTY = 40 * GIB;
    private static final long ROOM = 6 * GIB;
    private static final long H = 8 * GIB;
    private static final long OWN_EPOCH = 1;
    private static final Duration PACE = Duration.ofMinutes(2);

    private static final class Agent {
        final FakeHost host;
        final FakeTickets tickets;
        final SteppedClock clock = new SteppedClock(Instant.parse("2026-12-26T17:00:00Z"));
        final List<String> journal = new ArrayList<>();
        private final List<PollBody> polls = new ArrayList<>();
        private final List<PollReply> replies = new ArrayList<>();
        private final PollLoop loop;

        Agent(FakeHost host, FakeTickets tickets) {
            this.host = host;
            this.tickets = tickets;
            var refusals = Refusals.refusals(journal::add);
            var overbooking = Overbooking.overbooking(clock);
            var calls = new EntryFixtures.Calls();

            loop = PollLoop.pollLoop(WiredFixture.source(host, tickets, refusals, overbooking), this::exchange,
                                     WiredFixture.book(host, tickets, storing(tickets), refusals, overbooking), EntryFixtures.extras(calls),
                                     new EntryFixtures.MemoryEpochs(calls, OWN_EPOCH), FaultHook.none());
        }

        private Result<PollReply> exchange(PollBody body) {
            polls.add(body);
            return success(replies.removeFirst());
        }

        Agent polls(PollReply reply) {
            return after(PACE, reply);
        }

        Agent after(Duration step, PollReply reply) {
            clock.advance(step);
            replies.add(reply);
            loop.pollOnce().unwrap();
            return this;
        }

        /// What the next poll reports; its answer offers nothing and keeps the switch.
        PollBody next() {
            polls(slotted());
            return polls.getLast();
        }

        List<String> held() {
            return tickets.tickets().unwrap().stream().map(TicketId::value).toList();
        }

        String accept(String id) {
            return tickets.find(TicketId.fromWire(id), BookPaths.ACCEPT).unwrap().unwrap();
        }
    }

    /// Writes the whole record as production does, so the mark is read back from the text.
    private static WiredFixture.RecordingWriter storing(FakeTickets tickets) {
        return new WiredFixture.RecordingWriter() {
            @Override
            public Result<Unit> accept(AcceptRecord record) {
                tickets.file(record.id().value(), BookPaths.ACCEPT, BookStores.acceptText(record).unwrap());
                return super.accept(record);
            }
        };
    }

    private static Offer marked(String id, long budget) {
        return offer(id, budget).withSlot(Option.some(true));
    }

    private static AnswerBody body(Offer... offers) {
        return EntryFixtures.answer(Option.some(OWN_EPOCH), List.of(offers), List.of(), List.of());
    }

    /// An answer that switches the slot on.
    private static PollReply slotted(Offer... offers) {
        return PollReply.answered(body(offers).withSmallSlot(Option.some(true)));
    }

    /// The slot on, and a memory limit of 3 GiB.
    private static PollReply limited(Offer... offers) {
        return PollReply.answered(new AnswerBody(9, Option.some(OWN_EPOCH), List.of(offers), List.of(), List.of(), List.of(), List.of(), Option.some(3 * GIB), Option.none(), List.of())
                                      .withSmallSlot(Option.some(true)));
    }

    private static PollReply plain(Offer... offers) {
        return PollReply.answered(body(offers));
    }

    private static PollReply both(Offer... offers) {
        return PollReply.answered(body(offers).withSmallSlot(Option.some(true)).withOverbook(Option.some(150)));
    }

    private static FakeHost sliced(FakeHost host) {
        return host.file(HostPath.LOADAVG.path(), "0.10 0.20 0.10 2/1234 56789\n")
                   .cgroup(Cgroups.LOGIN, 3 * GIB, FakeHost.stat(0, 0, 0, 0, 0))
                   .cgroup(Cgroups.STANDING, 4 * GIB, FakeHost.stat(0, 0, 0, 0, 0));
    }

    private static FakeHost withAvailable(FakeHost host, long available) {
        return host.file(HostPath.MEMINFO.path(),
                         host.files().read(HostPath.MEMINFO.path()).unwrap() + "MemAvailable:   " + available / 1024 + " kB\n");
    }

    private static FakeHost host(Path root, long available) {
        return withAvailable(sliced(WiredFixture.quiet(root)), available);
    }

    private static Agent agent(Path root, long available) {
        return new Agent(host(root, available), FakeTickets.empty());
    }

    private static FakeTickets started(FakeTickets tickets, String id) {
        return tickets.granted(id, GIB).file(id, BookPaths.UNIT, "{}");
    }

    private static String perThread(String load) {
        return new BigDecimal(load).multiply(BigDecimal.valueOf(Runtime.getRuntime().availableProcessors()))
                                   .setScale(2, RoundingMode.HALF_UP)
                                   .toPlainString();
    }

    private static FakeHost load(FakeHost host, String one, String fifteen) {
        return host.file(HostPath.LOADAVG.path(), one + " 0.20 " + fifteen + " 2/1234 56789\n");
    }

    private static void assertNoRoom(Agent agent, String bound) {
        agent.polls(slotted()).polls(slotted(marked(B, GIB)));

        assertThat(agent.polls.getLast().slotFree()).isEqualTo(Option.some(0L));
        assertThat(agent.held()).doesNotContain(B);
        assertThat(agent.journal).singleElement().asString().contains(B + ": over-headroom: " + bound);
    }

    @Test
    void thePollReportsTheRoom_onlyWhileTheSwitchIsOn(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(slotted());

        assertThat(agent.polls.getLast().slotFree()).as("no answer yet").isEqualTo(Option.none());
        assertThat(agent.next().slotFree()).isEqualTo(Option.some(ROOM));
        agent.polls(PollReply.answered(body().withSmallSlot(Option.some(false)))).polls(plain());
        assertThat(agent.polls.getLast().slotFree()).isEqualTo(Option.none());
    }

    @Test
    void theBudgetIsAtMostTheRoom_toTheByte(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(slotted(marked(A, ROOM + 1))).polls(slotted(marked(B, ROOM)));

        assertThat(agent.held()).containsExactly(B);
        assertThat(agent.journal).singleElement().asString().contains(A + ": over-headroom: slot size");
    }

    @Test
    void aMemoryLimitBelowTheSlotSize_isTheRoom_toTheByte(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(limited(marked(A, 3 * GIB + 1))).polls(limited(marked(B, 3 * GIB)));

        assertThat(agent.polls.getLast().slotFree()).isEqualTo(Option.some(3 * GIB));
        assertThat(agent.held()).containsExactly(B);
        assertThat(agent.journal).singleElement().asString().contains(A + ": over-headroom: H");
    }

    @Test
    void theRoomIsWhatMemoryLeaves_toTheByte(@TempDir Path root) {
        var agent = agent(root, 9 * GIB).polls(slotted(marked(A, 3 * GIB + 1))).polls(slotted(marked(B, 3 * GIB)));

        assertThat(agent.polls.getLast().slotFree()).isEqualTo(Option.some(3 * GIB));
        assertThat(agent.held()).containsExactly(B);
        assertThat(agent.journal).singleElement().asString().contains(A + ": over-headroom: memory really free");
    }

    @Test
    void theSecondMarkedOfferOfAnAnswer_isJudgedAfterTheFirst(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(slotted(marked(A, GIB), marked(B, GIB)));

        assertThat(agent.held()).containsExactly(A);
        assertThat(agent.journal).singleElement().asString().contains(B + ": over-headroom: one job per 2 minutes");
    }

    @Test
    void anAcceptedJobNotStarted_isSubtractedFromTheRoom(@TempDir Path root) {
        var agent = agent(root, 13 * GIB).polls(slotted(marked(A, 4 * GIB))).polls(slotted(marked(B, 4 * GIB)));

        assertThat(agent.polls.getLast().slotFree()).isEqualTo(Option.some(3 * GIB));
        assertThat(agent.held()).containsExactly(A);
        assertThat(agent.journal).singleElement().asString().contains(B + ": over-headroom: memory really free");
    }

    @Test
    void aSlotJobIsNotInTheBookThatLeavesFree_butAnExclusiveOneStillNeedsItEmpty(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(slotted(marked(A, ROOM)));
        started(agent.tickets, A);

        assertThat(agent.next().free()).isEqualTo(H);
        assertThat(agent.polls.getLast().held()).contains(TicketId.fromWire(A));
        agent.polls(slotted(exclusive(B)));
        assertThat(agent.journal).singleElement().asString().contains(B + ": exclusive-needs-empty-book");
        agent.polls(slotted(offer(C, H)));
        assertThat(agent.held()).containsExactly(A, C);
    }

    @Test
    void anExclusiveOfferNeverTakesTheSlot(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(slotted(exclusive(A).withSlot(Option.some(true))));

        assertThat(agent.held()).doesNotContain(A);
        assertThat(agent.journal).singleElement().asString().contains(A + ": over-headroom: exclusive");
    }

    @Test
    void theMarkSurvivesARestart(@TempDir Path root) {
        var before = agent(root, PLENTY).polls(slotted(marked(A, ROOM)));
        var after = new Agent(before.host, before.tickets).polls(plain());

        assertThat(before.accept(A)).contains("\"slot\":true");
        assertThat(after.polls.getFirst().free()).isEqualTo(H);
        assertThat(after.polls.getFirst().slotFree()).isEqualTo(Option.none());
    }

    @Test
    void aSlotJobOfferedAgain_keepsItsMark(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(slotted(marked(A, ROOM))).polls(slotted(reoffer(A, ROOM, BookFixture.SEQ)));

        assertThat(agent.accept(A)).contains("\"slot\":true");
        assertThat(agent.next().free()).isEqualTo(H);
    }

    @Test
    void anOrdinaryJob_isRecordedAndBookedAsBefore(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(slotted(offer(A, 7 * GIB).withSlot(Option.some(false))));

        assertThat(agent.accept(A)).doesNotContain("slot");
        assertThat(agent.next().free()).isEqualTo(GIB);
        agent.polls(slotted(offer(B, GIB + 1)));
        assertThat(agent.journal).singleElement().asString().contains(B + ": over-headroom;");
    }

    @Test
    void anAnswerWithoutTheSwitch_refusesItsOwnMarkedOffer(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(slotted()).polls(plain(marked(A, GIB)));

        assertThat(agent.held()).doesNotContain(A);
        assertThat(agent.journal).singleElement().asString().contains(A + ": over-headroom: slot switched off");
        agent.polls(plain());
        assertThat(agent.polls.getLast().slotFree()).isEqualTo(Option.none());
    }

    @Test
    void anAnswerOfAnotherEpoch_orARetirement_endsTheSwitch(@TempDir Path root) {
        var foreign = PollReply.answered(EntryFixtures.answer(Option.some(OWN_EPOCH + 1), List.of(), List.of(), List.of()).withSmallSlot(Option.some(true)));
        var agent = agent(root.resolve("a"), PLENTY).polls(slotted()).polls(foreign).polls(plain());
        var retired = agent(root.resolve("b"), PLENTY).polls(slotted()).polls(PollReply.retired()).polls(plain());

        assertThat(agent.polls.getLast().slotFree()).isEqualTo(Option.none());
        assertThat(retired.polls.getLast().slotFree()).isEqualTo(Option.none());
    }

    @Test
    void aClosedGuard_leavesNoRoom(@TempDir Path root) {
        var closed = withAvailable(sliced(WiredFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, 1_034_240_000L, Option.none(), 0)),
                                   PLENTY);

        assertNoRoom(new Agent(closed, FakeTickets.empty()), "H while closed [reserve-low]");
    }

    @Test
    void withoutAMemAvailableLine_thereIsNoRoom(@TempDir Path root) {
        assertNoRoom(new Agent(sliced(WiredFixture.quiet(root)), FakeTickets.empty()), "memory really free");
    }

    @Test
    void sixGibOfAvailableMemory_leavesNoRoom(@TempDir Path root) {
        assertNoRoom(agent(root, 5 * GIB), "memory really free");
    }

    @Test
    void anUnreadableLoad_leavesNoRoom(@TempDir Path root) {
        var agent = agent(root, PLENTY);
        agent.host.file(HostPath.LOADAVG.path(), "nothing\n");

        assertNoRoom(agent, "load");
    }

    @Test
    void aOneMinuteLoadOfThreeQuartersPerThread_leavesNoRoom(@TempDir Path root) {
        var agent = agent(root, PLENTY);
        load(agent.host, perThread("0.75"), "0.10");

        assertNoRoom(agent, "load");
    }

    @Test
    void aFifteenMinuteLoadOfThreeQuartersPerThread_leavesNoRoom(@TempDir Path root) {
        var agent = agent(root, PLENTY);
        load(agent.host, "0.10", perThread("0.75"));

        assertNoRoom(agent, "load");
    }

    @Test
    void aJobAcceptedUnderTwoMinutesAgo_leavesNoRoom(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(slotted(offer(A, GIB))).after(Duration.ofSeconds(1), slotted(marked(B, GIB)));

        assertThat(agent.polls.getLast().slotFree()).isEqualTo(Option.some(0L));
        assertThat(agent.held()).containsExactly(A);
        assertThat(agent.journal).singleElement().asString().contains(B + ": over-headroom: one job per 2 minutes");
    }

    @Test
    void aLoadAboveOnePointThree_closesTheSlot_butNoOrdinaryOffer(@TempDir Path root) {
        var agent = agent(root, PLENTY);
        load(agent.host, perThread("1.40"), perThread("1.40"));
        agent.polls(slotted()).polls(slotted(marked(B, GIB))).polls(slotted(offer(C, H)));

        assertThat(agent.held()).containsExactly(C);
        assertThat(agent.journal).singleElement().asString().contains(B + ": over-headroom: load");
    }

    @Test
    void thePercentAndTheSwitch_holdSideBySide(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(both(marked(A, ROOM))).polls(both(offer(B, H)));

        assertThat(agent.held()).containsExactly(A, B);
        agent.polls(both());
        assertThat(agent.polls.getLast().free()).as("12 GiB of 150 percent, 8 booked").isEqualTo(4 * GIB);
        assertThat(agent.polls.getLast().slotFree()).isEqualTo(Option.some(ROOM));
        agent.polls(both(offer(C, 4 * GIB))).polls(both(marked(D, ROOM)));
        assertThat(agent.held()).containsExactly(A, B, C, D);
    }
}
