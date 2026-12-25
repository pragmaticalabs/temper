package org.pragmatica.temper.v2.agent;

import java.math.BigDecimal;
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

/// O-1224, through the production loop, book and poll source: the poll answer states a percent, the offers of that answer and the next poll
/// are judged by `max(H - book, min(H * percent / 100 - book, MemAvailable - 6 GiB - unstarted))`.
/// Fixture: H = 8 GiB, so 150 percent is 12 GiB. An accepted offer is in the book the next offer is judged by, as on a host.
/// Above H a job is taken only 2 minutes after any other: a host that opens empty would else start them all at once.
class OverbookedHostTest {
    private static final String A = "a00000000000";
    private static final String B = "b00000000000";
    private static final String C = "c00000000000";
    private static final String D = "d00000000000";
    private static final long PLENTY = 40 * GIB;
    private static final long OWN_EPOCH = 1;
    private static final Duration PACE = Duration.ofMinutes(2);

    /// One agent process over a host and its ticket directories; a second one over the same directories is the restarted agent.
    private static final class Agent {
        final FakeHost host;
        final FakeTickets tickets;
        final SteppedClock clock = new SteppedClock(Instant.parse("2026-12-25T17:00:00Z"));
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

        /// Two minutes after the poll before it, so the pace above H holds nothing back.
        Agent polls(PollReply reply) {
            return after(PACE, reply);
        }

        Agent after(Duration step, PollReply reply) {
            clock.advance(step);
            replies.add(reply);
            loop.pollOnce().unwrap();
            return this;
        }

        /// What the next poll reports; its answer states nothing and offers nothing.
        PollBody next() {
            polls(answered(Option.none()));
            return polls.getLast();
        }

        List<String> held() {
            return tickets.tickets().unwrap().stream().map(TicketId::value).toList();
        }
    }

    private static WiredFixture.RecordingWriter storing(FakeTickets tickets) {
        return new WiredFixture.RecordingWriter() {
            @Override
            public Result<Unit> accept(AcceptRecord record) {
                tickets.accepted(record.id().value(), record.seq(), record.b());
                return super.accept(record);
            }
        };
    }

    private static PollReply answered(Option<Integer> percent, Offer... offers) {
        return PollReply.answered(EntryFixtures.answer(Option.some(OWN_EPOCH), List.of(offers), List.of(), List.of()).withOverbook(percent));
    }

    private static PollReply overbooked(Offer... offers) {
        return answered(Option.some(150), offers);
    }

    private static FakeHost host(Path root, long available) {
        return withAvailable(sliced(WiredFixture.quiet(root)), "MemAvailable:   " + available / 1024 + " kB\n");
    }

    /// With its slices, and calm: without a load nothing goes above H.
    private static FakeHost sliced(FakeHost host) {
        return host.file(HostPath.LOADAVG.path(), "0.10 0.20 0.10 2/1234 56789\n")
                   .cgroup(Cgroups.LOGIN, 3 * GIB, FakeHost.stat(0, 0, 0, 0, 0))
                   .cgroup(Cgroups.STANDING, 4 * GIB, FakeHost.stat(0, 0, 0, 0, 0));
    }

    private static FakeHost withAvailable(FakeHost host, String line) {
        return host.file(HostPath.MEMINFO.path(), host.files().read(HostPath.MEMINFO.path()).unwrap() + line);
    }

    private static Agent agent(Path root, long available) {
        return new Agent(host(root, available), FakeTickets.empty());
    }

    /// A ticket with a grant whose unit has started: `unit.json` is there.
    private static FakeTickets started(FakeTickets tickets, String id, long b) {
        return tickets.accepted(id, 1, b).granted(id, b).file(id, BookPaths.UNIT, "{}");
    }

    @Test
    void thePercentJudgesTheOffersOfItsOwnAnswer_upToTheLastByte(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(overbooked(offer(A, 7 * GIB))).polls(overbooked(offer(B, 5 * GIB), offer(C, 1)));

        assertThat(agent.held()).containsExactly(A, B);
        assertThat(agent.journal).singleElement().asString().contains(C + ": over-headroom: percent of H;");
        assertThat(agent.next().refused()).as("the wire says the reason alone").containsExactly(PollBody.Refused.refused(TicketId.fromWire(C), "over-headroom"));
    }

    @Test
    void anAnswerWithoutThePercent_endsItForItsOwnOffers_andRevokesNothing(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(overbooked(offer(A, 7 * GIB)))
                                       .polls(overbooked(offer(B, 4 * GIB)))
                                       .polls(answered(Option.none(), offer(C, GIB)));

        assertThat(agent.held()).containsExactly(A, B);
        assertThat(agent.journal).singleElement().asString().contains(C + ": over-headroom;");
        assertThat(agent.next().free()).as("today's figure").isEqualTo(-3 * GIB);
    }

    @Test
    void aRestartedAgentBooksUpToH_untilAnAnswerStatesThePercentAgain(@TempDir Path root) {
        var before = agent(root, PLENTY).polls(overbooked(offer(A, 7 * GIB)));
        var after = new Agent(before.host, before.tickets).polls(overbooked());

        assertThat(after.polls.getFirst().free()).isEqualTo(GIB);
        assertThat(after.next().free()).isEqualTo(5 * GIB);
    }

    @Test
    void anAnswerOfAnotherEpoch_endsIt(@TempDir Path root) {
        var foreign = PollReply.answered(EntryFixtures.answer(Option.some(OWN_EPOCH + 1), List.of(), List.of(), List.of()).withOverbook(Option.some(150)));
        var agent = agent(root, PLENTY).polls(overbooked(offer(A, 7 * GIB))).polls(foreign);

        assertThat(agent.polls.getLast().free()).as("before the foreign answer").isEqualTo(5 * GIB);
        assertThat(agent.next().free()).isEqualTo(GIB);
    }

    @Test
    void aRetiredAnswer_endsIt(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(overbooked(offer(A, 7 * GIB))).polls(PollReply.retired());

        assertThat(agent.polls.getLast().free()).as("before the 410").isEqualTo(5 * GIB);
        assertThat(agent.next().free()).isEqualTo(GIB);
    }

    @Test
    void withoutAMemAvailableLine_theBookEndsAtH(@TempDir Path root) {
        var agent = new Agent(sliced(WiredFixture.quiet(root)), FakeTickets.empty()).polls(overbooked(offer(A, 7 * GIB), offer(B, 2 * GIB), offer(C, GIB)));

        assertThat(agent.held()).containsExactly(A, C);
        assertThat(agent.journal).singleElement().asString().contains(B + ": over-headroom: H;");
    }

    @Test
    void anExclusiveJobGetsH_andNeedsTheEmptyBook(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(overbooked(exclusive(A), exclusive(B)));

        assertThat(agent.held()).containsExactly(A);
        assertThat(agent.tickets.find(TicketId.fromWire(A), BookPaths.ACCEPT).unwrap().unwrap()).contains("" + 8 * GIB);
        assertThat(agent.journal).singleElement().asString().contains(B + ": exclusive-needs-empty-book;");
    }

    @Test
    void oneJobNeverGetsMoreThanH_thoughMoreIsFree(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(overbooked(offer(A, 8 * GIB + 1))).polls(overbooked(offer(B, 8 * GIB)));

        assertThat(agent.polls.getLast().free()).isEqualTo(12 * GIB);
        assertThat(agent.held()).containsExactly(B);
        assertThat(agent.journal).singleElement().asString().contains(A + ": over-headroom: H;");
    }

    /// The ruling of 2026-12-24: a job not started yet uses nothing, so `MemAvailable` still shows its memory as free. The poll reports the sum
    /// the next offer is judged by: 11 - 6 - 4 = 1 GiB, to the byte.
    @Test
    void twoJobsAreNotBookedIntoTheSameFreeMemory(@TempDir Path root) {
        var agent = new Agent(host(root, 11 * GIB), started(FakeTickets.empty(), "r00000000000", 4 * GIB)).polls(overbooked(offer(A, 4 * GIB))).polls(overbooked(offer(B, 4 * GIB)));

        assertThat(agent.held()).containsExactly("r00000000000", A);
        assertThat(agent.journal).singleElement().asString().contains(B + ": over-headroom: memory really free;");

        agent.polls(overbooked(offer(B, GIB + 1), offer(C, GIB)));

        assertThat(agent.polls.getLast().free()).isEqualTo(GIB);
        assertThat(agent.held()).containsExactly("r00000000000", A, C);
    }

    /// A grant is not a start: the source of a granted ticket is prepared for minutes, off the poll, before its unit exists.
    @Test
    void aJobIsSubtractedUntilItsUnitHasStarted_notOnlyUntilItsGrant(@TempDir Path root) {
        var agent = new Agent(host(root, 11 * GIB), started(FakeTickets.empty(), "r00000000000", 4 * GIB)).polls(overbooked(offer(A, 4 * GIB)));

        agent.tickets.granted(A, 4 * GIB);
        agent.polls(overbooked(offer(B, 4 * GIB)));
        assertThat(agent.polls.getLast().free()).as("granted, its source being prepared").isEqualTo(GIB);
        assertThat(agent.held()).doesNotContain(B);

        started(agent.tickets, A, 4 * GIB);
        agent.polls(overbooked(offer(C, 4 * GIB)));
        assertThat(agent.polls.getLast().free()).as("its unit has started").isEqualTo(4 * GIB);
        assertThat(agent.held()).contains(C);
    }

    @Test
    void aClosedGuard_leavesNothingFree(@TempDir Path root) {
        var closed = withAvailable(sliced(WiredFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, 1_034_240_000L, Option.none(), 0)),
                                   "MemAvailable:   " + PLENTY / 1024 + " kB\n");
        var agent = new Agent(closed, started(FakeTickets.empty(), "r00000000000", 2 * GIB)).polls(overbooked(offer(A, GIB))).polls(overbooked());

        assertThat(agent.polls.getFirst().free()).as("no percent yet: today's figure").isEqualTo(-2 * GIB);
        assertThat(agent.polls.getLast().free()).isZero();
        assertThat(agent.held()).doesNotContain(A);
        assertThat(agent.journal).singleElement().asString().contains(A + ": over-headroom: H while closed [reserve-low];");
    }

    @Test
    void theLoadLimitIsOnePointThreePerThread_andCountsOnlyWithAPercent(@TempDir Path root) {
        var limit = new BigDecimal("1.30").multiply(BigDecimal.valueOf(Runtime.getRuntime().availableProcessors()));
        var agent = agent(root, PLENTY);

        load(agent.host, limit);
        agent.polls(overbooked(offer(A, GIB)));
        assertThat(agent.held()).as("at the limit").containsExactly(A);

        load(agent.host, limit.add(new BigDecimal("0.01")));
        agent.polls(overbooked(offer(B, GIB)));
        assertThat(agent.held()).as("above the limit").containsExactly(A);
        assertThat(agent.polls.getLast().free()).isZero();
        assertThat(agent.journal).singleElement().asString().contains(B + ": over-headroom: load;");

        agent.polls(answered(Option.none(), offer(C, GIB)));
        assertThat(agent.held()).as("above the limit, no percent").containsExactly(A, C);
    }

    /// The first job is within H, the second passes it: the load judges the second alone.
    @Test
    void belowThreeQuartersPerThreadAJobGoesAboveH_byEitherFigure(@TempDir Path root) {
        assertThat(opened(root.resolve("a"), perThread("0.74") + " 0.20 " + perThread("0.74")).held()).containsExactly(A, B);
        assertHeldAtH(opened(root.resolve("b"), perThread("0.76") + " 0.20 0.10"));
        assertHeldAtH(opened(root.resolve("c"), "0.10 0.20 " + perThread("0.76")));
        assertHeldAtH(opened(root.resolve("d"), perThread("0.75") + " 0.20 0.10"));
        assertHeldAtH(opened(root.resolve("e"), "0.10 0.20 " + perThread("0.75")));
    }

    @Test
    void withoutTheOneMinuteLoad_nothingGoesAboveH(@TempDir Path root) {
        assertHeldAtH(opened(root.resolve("a"), "x 0.20 0.10"));
        assertThat(opened(root.resolve("b"), "0.10 0.20 x").held()).as("the 1-minute figure alone").containsExactly(A, B);

        var unread = agent(root.resolve("c"), PLENTY);

        unread.host.unreadable(HostPath.LOADAVG.path());
        assertHeldAtH(offered(unread));
    }

    /// 7 of 8 GiB are taken, then 5 GiB are offered, which 150 percent would allow, and 1 GiB, which H holds.
    private static Agent opened(Path root, String loads) {
        var agent = agent(root, PLENTY);

        agent.host.file(HostPath.LOADAVG.path(), loads + " 2/1234 56789\n");
        return offered(agent);
    }

    private static Agent offered(Agent agent) {
        return agent.polls(overbooked(offer(A, 7 * GIB))).polls(overbooked(offer(B, 5 * GIB))).polls(overbooked(offer(C, GIB)));
    }

    private static void assertHeldAtH(Agent agent) {
        assertThat(agent.held()).as("up to H").containsExactly(A, C);
        assertThat(agent.journal).singleElement().asString().contains(B + ": over-headroom: load above H;");
        assertThat(agent.polls.getLast().free()).as("what H leaves").isEqualTo(GIB);
    }

    private static String perThread(String load) {
        return new BigDecimal(load).multiply(BigDecimal.valueOf(Runtime.getRuntime().availableProcessors())).toPlainString();
    }

    @Test
    void aBurstOnOneMinuteAloneIsLoad(@TempDir Path root) {
        var agent = agent(root, PLENTY);

        agent.host.file(HostPath.LOADAVG.path(), "9999.00 0.20 0.10 2/1234 56789\n");
        agent.polls(overbooked(offer(A, GIB)));

        assertThat(agent.held()).isEmpty();
        assertThat(agent.journal).singleElement().asString().contains(A + ": over-headroom: load;");
    }

    @Test
    void theOtherLoadFigureStillCounts_whenOneIsNoNumber(@TempDir Path root) {
        var agent = agent(root, PLENTY);

        agent.host.file(HostPath.LOADAVG.path(), "x 0.20 9999.00 2/1234 56789\n");
        agent.polls(overbooked(offer(A, GIB)));
        agent.host.file(HostPath.LOADAVG.path(), "9999.00 0.20 x 2/1234 56789\n");
        agent.polls(overbooked(offer(B, GIB)));

        assertThat(agent.held()).isEmpty();
    }

    /// Up to H the offers of one answer are all taken; the next one waits, and what the poll reports says so.
    @Test
    void aboveHOneJobIsTakenPerTwoMinutes(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(overbooked(offer(A, 4 * GIB), offer(B, 4 * GIB), offer(C, GIB)));

        assertThat(agent.held()).as("the opening answer").containsExactly(A, B);
        assertThat(agent.journal).singleElement().asString().contains(C + ": over-headroom: one job per 2 minutes above H;");

        agent.after(PACE.minusMillis(1), overbooked(offer(C, GIB)));
        assertThat(agent.held()).as("one millisecond early").containsExactly(A, B);
        assertThat(agent.polls.getLast().free()).isZero();

        agent.after(Duration.ofMillis(1), overbooked(offer(C, GIB), offer(D, GIB)));
        assertThat(agent.polls.getLast().free()).as("two minutes after the last one").isEqualTo(4 * GIB);
        assertThat(agent.held()).containsExactly(A, B, C);
    }

    @Test
    void aJobTakenWithoutAPercent_startsThePaceToo(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(answered(Option.none(), offer(A, 8 * GIB))).after(Duration.ofMinutes(1), overbooked(offer(B, GIB)));

        assertThat(agent.held()).containsExactly(A);
    }

    @Test
    void aClockSetBack_doesNotHoldTheHostClosed(@TempDir Path root) {
        var agent = agent(root, PLENTY).polls(overbooked(offer(A, 8 * GIB))).after(Duration.ofHours(-1), overbooked(offer(B, GIB)));

        assertThat(agent.held()).containsExactly(A, B);
    }

    private static void load(FakeHost host, BigDecimal fifteen) {
        host.file(HostPath.LOADAVG.path(), "0.10 0.20 " + fifteen.toPlainString() + " 2/1234 56789\n");
    }
}
