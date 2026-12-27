package org.pragmatica.temper.v2.cli.wait;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// S5 WaitUnreachNotHitTest (S5:51, D:1394): N consecutive failed reads of one ticket end the wait with 21 at once; a success
/// resets the count; a failed read is never read as a verdict (never a hit, never a pass).
class WaitUnreachNotHitTest {
    @Test
    void nConsecutiveFailures_endTheWaitWith21_atTheNthRead() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("a", at -> unreachable());
        var result = run(spec(MINUTE.multipliedBy(30), 3, "a"), time, reads);

        assertThat(result.code()).isEqualTo(21);
        assertThat(result.outcome()).isEqualTo(WaitOutcome.UNREACH);
        assertThat(reads.readsOf("a")).containsExactly("a@0", "a@60", "a@120");
        assertThat(time.elapsed()).isEqualTo(Duration.ofSeconds(120));
    }

    @Test
    void aFailedRead_isNotAHit_theSubjectHasNoVerdictAndNoObservation() {
        var time = new FakeTime();
        var result = run(spec(MINUTE.multipliedBy(30), 2, "a"), time, new ScriptedReads(time).ticket("a", at -> unreachable()));
        var subject = result.subjects().getFirst();

        assertThat(subject.outcome()).isEqualTo(WaitOutcome.UNREACH);
        assertThat(subject.code()).isEqualTo(21);
        assertThat(subject.verdict().isPresent()).isFalse();
        assertThat(subject.observedAt().isPresent()).isFalse();
        assertThat(subject.artifactEndedAt().isPresent()).isFalse();
    }

    @Test
    void aSuccess_resetsTheCount_soScatteredFailuresNeverEndTheWait() {
        var time = new FakeTime();
        // elapsed seconds: 0 fail, 60 fail, 120 to 177 ok(running), 180 fail, 240 fail, 300 ok(passed): four failures, never three in a row
        var reads = new ScriptedReads(time).ticket("a",
                                                   at -> at.toSeconds() >= 120 && at.toSeconds() < 180
                                                         ? served(Verdict.Running.running("c"))
                                                         : at.toSeconds() >= 300
                                                           ? served(Verdict.Passed.passed())
                                                           : unreachable());
        var result = run(spec(MINUTE.multipliedBy(30), 3, "a"), time, reads);

        assertThat(result.code()).isZero();
        assertThat(result.outcome()).isEqualTo(WaitOutcome.OK);
    }

    @Test
    void unreachOfOneTicket_endsTheWait_evenWhenAnotherIsAlreadyTerminal() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("done", at -> served(Verdict.Passed.passed())).ticket("gone", at -> unreachable());
        var result = run(spec(MINUTE.multipliedBy(30), 2, "done", "gone"), time, reads);

        assertThat(result.code()).isEqualTo(21);
        assertThat(result.subjects().getFirst().outcome()).isEqualTo(WaitOutcome.OK);
    }
}
