package org.pragmatica.temper.v2.cli.wait;

import java.time.Duration;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// §9 "Alarms reach a reader" (S5:43): every `WaitResult` carries the open alarms, whatever way the wait ended, so a reader of
/// the result file sees the fleet's alarms beside the verdicts. One test per end of a wait (every `WaitEnd`); an alarms read that
/// fails leaves the list empty and the wait still ends with its own code (the alarms are beside the answer, never a part of it).
class AlarmsInEveryAnswerTest {
    private static final List<String> OPEN = List.of("queue-stuck", "host-silent-c3");

    private static ScriptedReads withAlarms(FakeTime time, String id, Function<Duration, Result<TicketReading>> script) {
        var reads = new ScriptedReads(time).ticket(id, script);

        reads.alarms = at -> Result.success(OPEN);

        return reads;
    }

    @Test
    void allTerminal_carriesTheAlarms() {
        var time = new FakeTime();
        var result = run(spec(MINUTE.multipliedBy(10), "t"), time, withAlarms(time, "t", at -> served(Verdict.Passed.passed())));

        assertThat(result.code()).isZero();
        assertThat(result.alarms()).isEqualTo(OPEN);
    }

    @Test
    void deadline_carriesTheAlarms() {
        var time = new FakeTime();
        var result = run(spec(MINUTE.multipliedBy(3), "t"), time, withAlarms(time, "t", at -> noVerdictYet()));

        assertThat(result.code()).isEqualTo(20);
        assertThat(result.alarms()).isEqualTo(OPEN);
    }

    @Test
    void unreach_carriesTheAlarms() {
        var time = new FakeTime();
        var result = run(spec(MINUTE.multipliedBy(10), 2, "t"), time, withAlarms(time, "t", at -> unreachable()));

        assertThat(result.code()).isEqualTo(21);
        assertThat(result.alarms()).isEqualTo(OPEN);
    }

    @Test
    void orphaned_carriesTheAlarms() {
        var time = new FakeTime();
        var parents = new FakeParents();

        parents.by = at -> Option.none();
        var result = run(spec(MINUTE.multipliedBy(10), "t"), time, parents, withAlarms(time, "t", at -> noVerdictYet()));

        assertThat(result.code()).isEqualTo(22);
        assertThat(result.alarms()).isEqualTo(OPEN);
    }

    @Test
    void protocol_carriesTheAlarms() {
        var time = new FakeTime();
        var result = run(spec(MINUTE.multipliedBy(10), "t"),
                         time,
                         withAlarms(time, "t", at -> ReadFailure.Protocol.protocol("test", "verdict BOGUS(x)").result()));

        assertThat(result.code()).isEqualTo(32);
        assertThat(result.alarms()).isEqualTo(OPEN);
    }

    @Test
    void refusedKey_carriesTheAlarms() {
        var time = new FakeTime();
        var result = run(spec(MINUTE.multipliedBy(10), "t"), time, withAlarms(time, "t", at -> ReadFailure.Auth.auth(401, "401").result()));

        assertThat(result.code()).isEqualTo(31);
        assertThat(result.alarms()).isEqualTo(OPEN);
    }

    @Test
    void missingRoute_carriesTheAlarms() {
        var time = new FakeTime();
        var result = run(spec(MINUTE.multipliedBy(10), "t"),
                         time,
                         withAlarms(time, "t", at -> ReadFailure.Missing.missing("/api/v1/tickets/t", "no route").result()));

        assertThat(result.code()).isEqualTo(30);
        assertThat(result.alarms()).isEqualTo(OPEN);
    }

    @Test
    void alarmsReadFailing_leavesThemEmpty_andTheWaitStillEndsWithItsOwnCode() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("t", at -> served(Verdict.Failed.failed(FailureKind.TESTS)));

        reads.alarms = at -> ReadFailure.Unreachable.unreachable(0, "connection refused").<List<String>> result();
        var result = run(spec(MINUTE.multipliedBy(10), "t"), time, reads);

        assertThat(result.code()).isEqualTo(10);
        assertThat(result.alarms()).isEmpty();
    }
}
