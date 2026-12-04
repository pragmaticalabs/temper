package org.pragmatica.temper.v2.cli.wait;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// G11: an answer this CLI cannot read (an unknown verdict name or version) ends the wait at once with 32, and the end still
/// yields a result (every wait exit writes the file). Added with the code, not red-first: it pins the PROTOCOL end the
/// protocol commit introduced.
class WaitProtocolEndTest {
    @Test
    void unreadableAnswer_endsTheWaitAt32_withAResult() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("ok", at -> served(Verdict.Passed.passed()))
                                           .ticket("odd", at -> ReadFailure.Protocol.protocol("test", "verdict BOGUS(x)").result());
        var result = run(spec(MINUTE.multipliedBy(10), "ok", "odd"), time, reads);

        assertThat(result.code()).isEqualTo(32);
        assertThat(result.outcome()).isEqualTo(WaitOutcome.PROTOCOL);
        assertThat(result.subjects().get(0).outcome()).isEqualTo(WaitOutcome.OK);
        assertThat(result.subjects().get(1).outcome()).isEqualTo(WaitOutcome.PROTOCOL);
        assertThat(time.elapsed().toSeconds()).isZero();
    }

    @Test
    void unreadableAnswer_isNotCountedAsAnUnreachableRead() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("odd", at -> ReadFailure.Protocol.protocol("test", "version 9").result());
        var result = run(spec(MINUTE.multipliedBy(10), 5, "odd"), time, reads);

        assertThat(result.code()).isEqualTo(32);
        assertThat(reads.readsOf("odd")).containsExactly("odd@0");
    }
}
