package org.pragmatica.temper.v2.cli.wait;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// S5 WaitSubjectTimesTest (S5:58): a fake controller and a fake clock: A is ingested at poll 1, B at poll 3. Each subject's
/// `observed_at` is the instant of the first read that showed it terminal; `artifact_ended_at` is the record's `ended_at`; a
/// subject that never read terminal has neither and only a `last_read_at`.
class WaitSubjectTimesTest {
    private static final Instant ENDED_A = T0.minusSeconds(100);
    private static final Instant ENDED_B = T0.plusSeconds(150);

    @Test
    void observedAt_isThePollThatSawItTerminal_artifactEndedAt_isTheRecords() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time)
            .ticket("A", at -> at.toSeconds() < 60 ? noVerdictYet() : servedEnded(Verdict.Passed.passed(), ENDED_A))
            .ticket("B", at -> at.toSeconds() < 180 ? noVerdictYet() : servedEnded(Verdict.Passed.passed(), ENDED_B));

        reads.alarms = at -> Result.success(List.of("al-1"));
        var result = run(spec(MINUTE.multipliedBy(10), "A", "B"), time, reads);
        var a = result.subjects().get(0);
        var b = result.subjects().get(1);

        assertThat(a.observedAt().map(found -> found.value()).or(Instant.EPOCH)).isEqualTo(T0.plusSeconds(60));
        assertThat(a.artifactEndedAt().map(found -> found.value()).or(Instant.EPOCH)).isEqualTo(ENDED_A);
        assertThat(a.lastReadAt().value()).isEqualTo(T0.plusSeconds(60));
        assertThat(b.observedAt().map(found -> found.value()).or(Instant.EPOCH)).isEqualTo(T0.plusSeconds(180));
        assertThat(b.artifactEndedAt().map(found -> found.value()).or(Instant.EPOCH)).isEqualTo(ENDED_B);
        assertThat(b.lastReadAt().value()).isEqualTo(T0.plusSeconds(180));
        assertThat(result.startedAt().value()).isEqualTo(T0);
        assertThat(result.endedAt().value()).isEqualTo(T0.plusSeconds(180));
        assertThat(result.alarms()).containsExactly("al-1");
    }

    @Test
    void aTerminalSubject_isNotReadAgain() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time)
            .ticket("A", at -> servedEnded(Verdict.Passed.passed(), ENDED_A))
            .ticket("B", at -> at.toSeconds() < 120 ? noVerdictYet() : servedEnded(Verdict.Passed.passed(), ENDED_B));

        run(spec(MINUTE.multipliedBy(10), "A", "B"), time, reads);

        assertThat(reads.readsOf("A")).containsExactly("A@0");
        assertThat(reads.readsOf("B")).startsWith("B@0", "B@3", "B@6").endsWith("B@120");
    }

    @Test
    void deadline_leavesOnlyLastReadAt_theLastSuccessfulRead() {
        var time = new FakeTime();
        // reads succeed (no verdict yet) until 240 s, then the controller is unreachable until the deadline at 360 s
        var reads = new ScriptedReads(time).ticket("A", at -> at.toSeconds() <= 240 ? noVerdictYet() : unreachable());
        var result = run(spec(MINUTE.multipliedBy(6), 99, "A"), time, reads);
        var a = result.subjects().getFirst();

        assertThat(result.code()).isEqualTo(20);
        assertThat(a.outcome()).isEqualTo(WaitOutcome.DEADLINE);
        assertThat(a.observedAt().isPresent()).isFalse();
        assertThat(a.artifactEndedAt().isPresent()).isFalse();
        assertThat(a.lastReadAt().value()).isEqualTo(T0.plusSeconds(240));
        assertThat(result.endedAt().value()).isEqualTo(T0.plusSeconds(360));
    }

    @Test
    void aSubjectNeverReadSuccessfully_hasTheWaitsStartAsLastReadAt() {
        var time = new FakeTime();
        var result = run(spec(MINUTE.multipliedBy(3), 99, "A"), time, new ScriptedReads(time).ticket("A", at -> unreachable()));

        assertThat(result.subjects().getFirst().lastReadAt().value()).isEqualTo(T0);
    }
}
