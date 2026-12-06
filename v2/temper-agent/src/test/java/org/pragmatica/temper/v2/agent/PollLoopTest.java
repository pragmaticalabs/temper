package org.pragmatica.temper.v2.agent;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.EntryFixtures.Calls;
import org.pragmatica.temper.v2.agent.EntryFixtures.Halted;
import org.pragmatica.temper.v2.agent.entry.EpochStore;
import org.pragmatica.temper.v2.agent.entry.FaultPoint;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;
import static org.pragmatica.temper.v2.agent.EntryFixtures.ID;
import static org.pragmatica.temper.v2.agent.EntryFixtures.OTHER;
import static org.pragmatica.temper.v2.agent.EntryFixtures.answer;
import static org.pragmatica.temper.v2.agent.EntryFixtures.offer;

/// IB1's order, as the agent applies one answer (design 5.1, IB1 steps 1-4): the offer is accepted before anything else, a start
/// needs `running[]` AND an `accept.json`, `revoked[]` deletes, and the epoch rules decide whether an answer counts at all. The
/// fault points sit between those steps: each is reachable and stops the flow exactly there.
class PollLoopTest {
    private static final TicketId GONE = TicketId.ticketId("t00000000003").unwrap();

    private static PollReply full(long epochOnAnswer) {
        return new PollReply.Answered(answer(epochOnAnswer == 0 ? none() : some(epochOnAnswer),
                                             List.of(offer(ID, 3)),
                                             List.of(ID, OTHER),
                                             List.of(GONE)));
    }

    @Test
    void answer_isAppliedInIb1Order_offersThenRunningThenRevoked() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), full(0), EntryFixtures.recordingOnly(calls));

        assertThat(loop.pollOnce().isSuccess()).isTrue();
        assertThat(calls.list).containsExactly("snapshot@4", "exchange@4", "hook:ib1-step3-answer-read",
                                               "accept:t00000000001", "hook:ib1-step1-accept-written",
                                               "grant:t00000000001@4/9", "hook:ib1-step4-grant-written", "start:t00000000001",
                                               "grant:t00000000002@4/9",
                                               "hook:ib1-step4-revoked", "revoke:t00000000003",
                                               "extras");
    }

    @Test
    void running_withoutAcceptJson_startsNothing() {
        var calls = new Calls();
        var reply = new PollReply.Answered(answer(none(), List.of(), List.of(OTHER), List.of()));
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), reply, EntryFixtures.recordingOnly(calls));

        loop.pollOnce();

        assertThat(calls.list).contains("grant:t00000000002@4/9").doesNotContain("start:t00000000002");
        assertThat(calls.list).noneMatch(call -> call.contains("grant-written"));
    }

    @ParameterizedTest
    @EnumSource(value = FaultPoint.class, names = {"ACCEPT_WRITTEN", "ANSWER_READ", "GRANT_WRITTEN", "ACCEPT_DELETING"})
    void faultPoint_selected_stopsTheFlowExactlyThere(FaultPoint point) {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), full(0), EntryFixtures.haltingAt(calls, point));

        assertThatThrownBy(loop::pollOnce).isInstanceOfSatisfying(Halted.class, halted -> assertThat(halted.point).isEqualTo(point));
        assertThat(calls.list.getLast()).isEqualTo("hook:" + point.text());
        assertThat(calls.list).containsOnlyOnce("hook:" + point.text());
    }

    @Test
    void faultPoint_selectedAtGrant_leavesTheUnitUnstarted() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), full(0), EntryFixtures.haltingAt(calls, FaultPoint.GRANT_WRITTEN));

        assertThatThrownBy(loop::pollOnce).isInstanceOf(Halted.class);
        assertThat(calls.list).contains("grant:t00000000001@4/9").doesNotContain("start:t00000000001");
    }

    @Test
    void faultPoint_selectedAtAnswerRead_appliesNothing() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), full(0), EntryFixtures.haltingAt(calls, FaultPoint.ANSWER_READ));

        assertThatThrownBy(loop::pollOnce).isInstanceOf(Halted.class);
        assertThat(calls.list).noneMatch(call -> call.startsWith("accept:") || call.startsWith("grant:") || call.startsWith("revoke:"));
    }

    @Test
    void noFaultSelected_neverHalts() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), full(0), EntryFixtures.recordingOnly(calls));

        assertThat(loop.pollOnce().isSuccess()).isTrue();
    }

    @Test
    void firstAnswer_withAnEpoch_isAdopted_andOlderDirectoriesDiscarded() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 0, List.of(ID), full(5), EntryFixtures.recordingOnly(calls));

        loop.pollOnce();

        assertThat(calls.list).containsSubsequence("discard-older:5", "epoch:5", "accept:t00000000001", "grant:t00000000001@5/9", "start:t00000000001");
    }

    @Test
    void answer_ofAnotherEpoch_isIgnored() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), full(5), EntryFixtures.recordingOnly(calls));

        assertThat(loop.pollOnce().isSuccess()).isTrue();
        assertThat(calls.list).doesNotContain("epoch:5", "accept:t00000000001", "start:t00000000001", "extras");
    }

    @Test
    void answer_withoutAnEpoch_whileNoneIsOwned_isIgnored() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 0, List.of(ID), full(0), EntryFixtures.recordingOnly(calls));

        loop.pollOnce();

        assertThat(calls.list).doesNotContain("accept:t00000000001", "start:t00000000001", "extras");
    }

    @Test
    void answer_ofTheOwnEpoch_isApplied() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), full(4), EntryFixtures.recordingOnly(calls));

        loop.pollOnce();

        assertThat(calls.list).contains("accept:t00000000001", "start:t00000000001").doesNotContain("epoch:4");
    }

    @Test
    void retired_stopsEverything_andForgetsTheEpoch_soTheReadmitIsAdopted() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), new PollReply.Retired(), EntryFixtures.recordingOnly(calls));

        assertThat(loop.pollOnce().isSuccess()).isTrue();
        assertThat(calls.list).containsSubsequence("retire", "epoch:0").doesNotContain("extras");
    }

    @Test
    void sourceFailure_sendsNothing() {
        var calls = new Calls();
        var failing = PollLoop.pollLoop(epoch -> Causes.cause("no state").result(),
                                        EntryFixtures.answering(calls, full(0)),
                                        new EntryFixtures.RecordingBook(calls, List.of()),
                                        EntryFixtures.extras(calls),
                                        new EntryFixtures.MemoryEpochs(calls, 4),
                                        EntryFixtures.recordingOnly(calls));

        assertThat(failing.pollOnce().isFailure()).isTrue();
        assertThat(calls.list).isEmpty();
    }

    @Test
    void transportFailure_isAFailure_andAppliesNothing() {
        var calls = new Calls();
        var failing = PollLoop.pollLoop(EntryFixtures.source(calls),
                                        body -> Causes.cause("unreachable").result(),
                                        new EntryFixtures.RecordingBook(calls, List.of()),
                                        EntryFixtures.extras(calls),
                                        new EntryFixtures.MemoryEpochs(calls, 4),
                                        EntryFixtures.recordingOnly(calls));

        assertThat(failing.pollOnce().isFailure()).isTrue();
        assertThat(calls.list).doesNotContain("extras");
        assertThat(calls.list).noneMatch(call -> call.startsWith("hook:"));
    }

    @Test
    void bookFailure_stopsTheApplication_andIsReportedForTheNextPoll() {
        var calls = new Calls();
        var failing = PollLoop.pollLoop(EntryFixtures.source(calls),
                                        EntryFixtures.answering(calls, full(0)),
                                        new EntryFixtures.RecordingBook(calls, List.of(ID)) {
                                            @Override
                                            public Result<org.pragmatica.lang.Unit> accept(org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer offer) {
                                                return Causes.cause("disk full").result();
                                            }
                                        },
                                        EntryFixtures.extras(calls),
                                        new EntryFixtures.MemoryEpochs(calls, 4),
                                        EntryFixtures.recordingOnly(calls));

        assertThat(failing.pollOnce().isFailure()).isTrue();
        assertThat(calls.list).doesNotContain("extras", "start:t00000000001");
        assertThat(calls.list).noneMatch(call -> call.equals("hook:ib1-step1-accept-written"));
    }

    private enum Kill {
        AT_DISCARD,
        AT_EPOCH_WRITE
    }

    /// The agent process dying: stops the flow at the seam where it happens.
    private static final class Killed extends RuntimeException {}

    /// The job directories on disk, by epoch: a discard removes every older one; armed, it dies instead.
    private static final class Directories extends EntryFixtures.RecordingBook {
        final Set<Long> epochs = new TreeSet<>(Set.of(3L, 5L));
        boolean armed;

        Directories(EntryFixtures.Calls calls, boolean armed) {
            super(calls, List.of());
            this.armed = armed;
        }

        @Override
        public Result<Unit> discardOlderThan(long epoch) {
            if (armed) {
                throw new Killed();
            }
            epochs.removeIf(owned -> owned < epoch);
            return super.discardOlderThan(epoch);
        }
    }

    /// The epoch file; armed, a write dies instead of landing.
    private static final class Epoch implements EpochStore {
        private final EntryFixtures.MemoryEpochs inner;
        boolean armed;

        Epoch(EntryFixtures.Calls calls, boolean armed) {
            this.inner = new EntryFixtures.MemoryEpochs(calls, 0);
            this.armed = armed;
        }

        @Override
        public Result<Long> read() {
            return inner.read();
        }

        @Override
        public Result<Unit> write(long epoch) {
            if (armed) {
                throw new Killed();
            }
            return inner.write(epoch);
        }
    }

    /// IB1 adopt (design 3.2): a kill at any point of the adoption, then a restart, leaves only the current epoch's directories. The
    /// agent that owns no epoch polls with epoch 0, so the restarted answer states the epoch again and adopts it.
    @ParameterizedTest
    @EnumSource(Kill.class)
    void adopt_killedAtAnyPoint_thenRestarted_leavesOnlyTheCurrentEpochDirectories(Kill kill) {
        var calls = new Calls();
        var directories = new Directories(calls, kill == Kill.AT_DISCARD);
        var epochs = new Epoch(calls, kill == Kill.AT_EPOCH_WRITE);
        var reply = new PollReply.Answered(answer(some(5L), List.of(), List.of(), List.of()));
        var starting = PollLoop.pollLoop(EntryFixtures.source(calls), EntryFixtures.answering(calls, reply), directories,
                                              EntryFixtures.extras(calls), epochs, EntryFixtures.recordingOnly(calls));

        assertThatThrownBy(starting::pollOnce).isInstanceOf(Killed.class);
        directories.armed = false;
        epochs.armed = false;
        var restarted = PollLoop.pollLoop(EntryFixtures.source(calls), EntryFixtures.answering(calls, reply), directories,
                                          EntryFixtures.extras(calls), epochs, EntryFixtures.recordingOnly(calls));

        assertThat(restarted.pollOnce().isSuccess()).isTrue();
        assertThat(directories.epochs).containsExactly(5L);
        assertThat(epochs.read().unwrap()).isEqualTo(5L);
    }
}
