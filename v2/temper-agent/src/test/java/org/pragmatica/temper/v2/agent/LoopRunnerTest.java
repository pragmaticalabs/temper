package org.pragmatica.temper.v2.agent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.EntryFixtures.Calls;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.adapter.LoopRunner;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;

/// A poll failure is logged and retried, never fatal (brief item 2; design 5.1 reconnection): the runner keeps polling through
/// failures, backs off between them, returns to the period after a success, and stops only when it is told to or cannot sleep.
class LoopRunnerTest {
    private final List<Duration> slept = new ArrayList<>();
    private final List<String> logged = new ArrayList<>();
    private final List<Alarm> alarms = new ArrayList<>();

    private PollLoop loopFailing(int failures, Calls calls) {
        var attempts = new AtomicInteger();
        var ok = PollReply.answered(new AnswerBody(1, none(), List.of(), List.of(), List.of(), List.of(), List.of(), none(), none(), List.of()));

        return PollLoop.pollLoop(EntryFixtures.source(calls),
                                 body -> exchange(calls, attempts, failures, ok, body),
                                 new EntryFixtures.RecordingBook(calls, List.of()),
                                 EntryFixtures.extras(calls),
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 EntryFixtures.recordingOnly(calls));
    }

    private static Result<PollReply> exchange(Calls calls, AtomicInteger attempts, int failures, PollReply ok, PollBody body) {
        calls.add("exchange@" + body.epoch());

        return attempts.incrementAndGet() <= failures
               ? Causes.cause("connection refused").result()
               : success(ok);
    }

    private PollLoop loopRejected(int attempts, Calls calls) {
        var seen = new AtomicInteger();

        return PollLoop.pollLoop(EntryFixtures.source(calls),
                                 body -> seen.incrementAndGet() <= attempts
                                         ? AgentError.KeyRejected.keyRejected(401).result()
                                         : Causes.cause("unused").result(),
                                 new EntryFixtures.RecordingBook(calls, List.of()),
                                 EntryFixtures.extras(calls),
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 EntryFixtures.recordingOnly(calls));
    }

    private Unit run(PollLoop loop, int iterations) {
        var remaining = new AtomicInteger(iterations);

        return LoopRunner.run(loop, duration -> {
            slept.add(duration);
            return success(unit());
        }, () -> 0, logged::add, alarms::add, () -> remaining.getAndDecrement() > 0);
    }

    @Test
    void failures_areLoggedAndRetried_neverFatal() {
        var calls = new Calls();

        run(loopFailing(2, calls), 4);

        assertThat(calls.list.stream().filter(call -> call.startsWith("exchange@")).count()).isEqualTo(4);
        assertThat(logged).hasSize(2);
        assertThat(logged).allMatch(line -> line.contains("poll failed"));
    }

    @Test
    void delay_backsOffOnFailures_andReturnsToThePeriodAfterASuccess() {
        run(loopFailing(2, new Calls()), 4);

        assertThat(slept).containsExactly(Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(5), Duration.ofSeconds(5));
    }

    @Test
    void aSleepThatFails_endsTheLoop() {
        var calls = new Calls();
        var polls = new AtomicInteger();

        LoopRunner.run(loopFailing(0, calls), duration -> Causes.cause("interrupted").result(), () -> 0, logged::add, alarms::add, () -> polls.getAndIncrement() < 10);

        assertThat(calls.list.stream().filter(call -> call.startsWith("exchange@")).count()).isEqualTo(1);
    }

    @Test
    void rejectedKey_raisesTheAlarmOnEveryAttempt_andWaitsAtTheCeiling() {
        run(loopRejected(4, new Calls()), 4);

        assertThat(alarms).containsExactly(Alarm.KEY_REJECTED, Alarm.KEY_REJECTED, Alarm.KEY_REJECTED, Alarm.KEY_REJECTED);
        assertThat(slept).containsExactly(Duration.ofSeconds(60), Duration.ofSeconds(60), Duration.ofSeconds(60), Duration.ofSeconds(60));
        assertThat(logged).hasSize(4).allMatch(line -> line.contains("poll failed") && line.contains("401"));
    }

    @Test
    void rejectedKey_isNeverRetriedSilently_whateverTheJitter() {
        var calls = new Calls();
        var wait = new ArrayList<Duration>();
        var remaining = new AtomicInteger(2);

        LoopRunner.run(loopRejected(2, calls), duration -> {
            wait.add(duration);
            return success(unit());
        }, () -> 0.99, logged::add, alarms::add, () -> remaining.getAndDecrement() > 0);

        assertThat(alarms).hasSize(2);
        assertThat(wait).containsOnly(Duration.ofSeconds(60));
    }

    @Test
    void otherFailures_raiseNoAlarm() {
        run(loopFailing(3, new Calls()), 3);

        assertThat(alarms).isEmpty();
    }

    @Test
    void alarmLine_namesTheAlarm_forTheUnitsJournal() {
        assertThat(AgentMain.alarmLine(Alarm.KEY_REJECTED)).contains("key-rejected").contains("alarm");
    }
}
