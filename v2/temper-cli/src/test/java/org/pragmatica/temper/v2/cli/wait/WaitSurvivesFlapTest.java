package org.pragmatica.temper.v2.cli.wait;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// S5 WaitSurvivesFlapTest (S5:54, D:1394): 90 s of failed or silent reads inside a 10 minute deadline do not end the wait with 21
/// or 24; it returns the record's own code once the controller answers again. Time is the fake clock's (G10).
class WaitSurvivesFlapTest {
    @Test
    void ninetySecondsOfFailedReads_thenTheRecord_returnsTheRecordsCode() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("a",
                                                   at -> at.toSeconds() < 90
                                                         ? unreachable()
                                                         : served(Verdict.Failed.failed(FailureKind.TESTS)));
        var result = run(spec(MINUTE.multipliedBy(10), "a"), time, reads);

        assertThat(result.code()).isEqualTo(10);
        assertThat(reads.readsOf("a")).containsExactly("a@0", "a@60", "a@120");
    }

    @Test
    void ninetySecondsOfSilence_thenTheRecord_returnsTheRecordsCode() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("a",
                                                   at -> at.toSeconds() < 90
                                                         ? served(Verdict.Running.running("tunnel-down"))
                                                         : served(Verdict.Passed.passed()));
        var result = run(spec(MINUTE.multipliedBy(10), "a"), time, reads);

        assertThat(result.code()).isZero();
    }

    @Test
    void aFlapLongerThanTheLimit_isUnreach_notAPass() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("a",
                                                   at -> at.toSeconds() < 600
                                                         ? unreachable()
                                                         : served(Verdict.Passed.passed()));
        var result = run(spec(MINUTE.multipliedBy(10), "a"), time, reads);

        assertThat(result.code()).isEqualTo(21);
    }
}
