package org.pragmatica.temper.v2.cli.wait;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Cause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// C-S5M-WAIT: a wait retries only what can heal. A revoked key ends the wait with 31 after exactly ONE read, a missing route
/// with 30 after exactly one read (no retry, no waiting a minute): the wait ends with the failure itself and writes no result
/// file (no `WaitEnd` of the protocol carries 30 or 31; MARKED GUESS, the lead may add them). A server error and a 429 still
/// heal; a status outside the closed table (a 302, a 418) ends the wait at once with 32 (C-S5M-WP4), read through the real table.
class WaitTerminalReadTest {
    private static ReadFailure endedWith(FakeTime time, ScriptedReads reads, String... ids) {
        var parents = new FakeParents();

        parents.time = time;

        var result = Waiter.run(spec(MINUTE.multipliedBy(10), ids), time, time, parents, reads);
        var holder = new Cause[1];

        result.onFailure(cause -> holder[0] = cause);

        assertThat(holder[0]).as("the wait ended with a failure, not a result: %s", result).isInstanceOf(ReadFailure.class);

        return (ReadFailure) holder[0];
    }

    @Test
    void revokedKey_is31_afterExactlyOneRead() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("t", at -> ReadFailure.Auth.auth(401, "401").result());
        var failure = endedWith(time, reads, "t");

        assertThat(failure).isInstanceOf(ReadFailure.Auth.class);
        assertThat(failure.code()).isEqualTo(31);
        assertThat(reads.readsOf("t")).containsExactly("t@0");
        assertThat(time.elapsed().toSeconds()).isZero();
    }

    @Test
    void missingRoute_is30_afterExactlyOneRead() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("t", at -> ReadFailure.Missing.missing("/api/v1/tickets/t", "no such route: /api/v1/tickets/t").result());
        var failure = endedWith(time, reads, "t");

        assertThat(failure).isInstanceOf(ReadFailure.Missing.class);
        assertThat(failure.code()).isEqualTo(30);
        assertThat(failure.message()).contains("/api/v1/tickets/t");
        assertThat(reads.readsOf("t")).containsExactly("t@0");
        assertThat(time.elapsed().toSeconds()).isZero();
    }

    @Test
    void revokedKey_afterAnotherTicketWasRead_stillEndsAtOnce() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("ok", at -> served(Verdict.Passed.passed()))
                                           .ticket("t", at -> ReadFailure.Auth.auth(401, "401").result());
        var failure = endedWith(time, reads, "ok", "t");

        assertThat(failure.code()).isEqualTo(31);
        assertThat(reads.readsOf("t")).hasSize(1);
    }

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
}
