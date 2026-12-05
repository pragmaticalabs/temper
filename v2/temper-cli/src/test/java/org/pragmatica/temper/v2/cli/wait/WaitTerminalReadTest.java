package org.pragmatica.temper.v2.cli.wait;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// C-S5M-WAIT: a wait retries only what can heal. A server error and a 429 heal; a status outside the closed table (a 302, a 418)
/// ends the wait at once with 32 (C-S5M-WP4), read through the real table. The ends that cannot heal at 30 and 31 are pinned,
/// with their result, in `WaitRefusedEndsWithResultTest`.
class WaitTerminalReadTest {
    @Test
    void serverError_heals_andTheWaitReadsTheVerdictAfterIt() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("t", at -> at.toSeconds() < 120
                                                              ? ReadFailure.Unreachable.unreachable(503, "the controller answered 503").result()
                                                              : served(Verdict.Passed.passed()));
        var result = run(spec(MINUTE.multipliedBy(10), "t"), time, reads);

        assertThat(result.code()).isZero();
        assertThat(reads.readsOf("t")).hasSizeGreaterThan(2);
    }

    private static java.util.function.Function<java.time.Duration, org.pragmatica.lang.Result<TicketReading>> answeringStatus(int status) {
        return at -> ReadFailure.ofStatus(status, "/api/v1/tickets/t").flatMap(_ -> served(Verdict.Passed.passed()));
    }

    @Test
    void redirect302_is32_afterExactlyOneRead() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("t", answeringStatus(302));
        var result = run(spec(MINUTE.multipliedBy(10), "t"), time, reads);

        assertThat(result.code()).isEqualTo(32);
        assertThat(result.outcome()).isEqualTo(org.pragmatica.temper.v2.protocol.wait.WaitOutcome.PROTOCOL);
        assertThat(reads.readsOf("t")).containsExactly("t@0");
        assertThat(time.elapsed().toSeconds()).isZero();
    }

    @Test
    void teapot418_is32_afterExactlyOneRead() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("t", answeringStatus(418));
        var result = run(spec(MINUTE.multipliedBy(10), "t"), time, reads);

        assertThat(result.code()).isEqualTo(32);
        assertThat(reads.readsOf("t")).containsExactly("t@0");
    }

    @Test
    void tooManyRequests429_isRetried_andTheWaitReadsTheVerdictAfterIt() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("t", at -> at.toSeconds() < 120 ? answeringStatus(429).apply(at) : served(Verdict.Passed.passed()));
        var result = run(spec(MINUTE.multipliedBy(10), "t"), time, reads);

        assertThat(result.code()).isZero();
        assertThat(reads.readsOf("t")).hasSizeGreaterThan(2);
    }

    @Test
    void everyStatusOutsideTheTable_endsTheWaitAt32_afterExactlyOneRead() {
        for (var status : new int[]{100, 101, 201, 407, 600}) {
            var time = new FakeTime();
            var reads = new ScriptedReads(time).ticket("t", answeringStatus(status));
            var result = run(spec(MINUTE.multipliedBy(10), "t"), time, reads);

            assertThat(result.code()).as("status %d", status).isEqualTo(32);
            assertThat(reads.readsOf("t")).as("status %d", status).containsExactly("t@0");
        }
    }
}
