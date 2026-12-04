package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.EntryFixtures.Calls;
import org.pragmatica.temper.v2.agent.EntryFixtures.Halted;
import org.pragmatica.temper.v2.agent.entry.FaultPoint;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.temper.v2.agent.EntryFixtures.ID;
import static org.pragmatica.temper.v2.agent.EntryFixtures.OTHER;
import static org.pragmatica.temper.v2.agent.EntryFixtures.answer;
import static org.pragmatica.temper.v2.agent.EntryFixtures.offer;

/// IB1's order, as the agent applies one answer (design 5.1, IB1 steps 1-4): the offer is accepted before anything else, a start
/// needs `running[]` AND an `accept.json`, `revoked[]` deletes, and the epoch rules decide whether an answer counts at all. The
/// fault points sit between those steps: each is reachable and stops the flow exactly there.
class PollLoopTest {
    private static final TicketId GONE = TicketId.ticketId("t3").unwrap();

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
                                               "accept:t1", "hook:ib1-step1-accept-written",
                                               "grant:t1@4/9", "hook:ib1-step4-grant-written", "start:t1",
                                               "grant:t2@4/9",
                                               "hook:ib1-step4-revoked", "revoke:t3",
                                               "extras");
    }

    @Test
    void running_withoutAcceptJson_startsNothing() {
        var calls = new Calls();
        var reply = new PollReply.Answered(answer(none(), List.of(), List.of(OTHER), List.of()));
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), reply, EntryFixtures.recordingOnly(calls));

        loop.pollOnce();

        assertThat(calls.list).contains("grant:t2@4/9").doesNotContain("start:t2");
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
        assertThat(calls.list).contains("grant:t1@4/9").doesNotContain("start:t1");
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

        assertThat(calls.list).containsSubsequence("epoch:5", "discard-older:5", "accept:t1", "grant:t1@5/9", "start:t1");
    }

    @Test
    void answer_ofAnotherEpoch_isIgnored() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), full(5), EntryFixtures.recordingOnly(calls));

        assertThat(loop.pollOnce().isSuccess()).isTrue();
        assertThat(calls.list).doesNotContain("epoch:5", "accept:t1", "start:t1", "extras");
    }

    @Test
    void answer_withoutAnEpoch_whileNoneIsOwned_isIgnored() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 0, List.of(ID), full(0), EntryFixtures.recordingOnly(calls));

        loop.pollOnce();

        assertThat(calls.list).doesNotContain("accept:t1", "start:t1", "extras");
    }

    @Test
    void answer_ofTheOwnEpoch_isApplied() {
        var calls = new Calls();
        var loop = EntryFixtures.loop(calls, 4, List.of(ID), full(4), EntryFixtures.recordingOnly(calls));

        loop.pollOnce();

        assertThat(calls.list).contains("accept:t1", "start:t1").doesNotContain("epoch:4");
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
        assertThat(calls.list).doesNotContain("extras", "start:t1");
        assertThat(calls.list).noneMatch(call -> call.equals("hook:ib1-step1-accept-written"));
    }
}
