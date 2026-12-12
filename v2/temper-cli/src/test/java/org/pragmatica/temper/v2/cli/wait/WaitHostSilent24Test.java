package org.pragmatica.temper.v2.cli.wait;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// S5 WaitHostSilent24Test (S5:53, D:1394-1405): the deadline passes while a ticket displays `RUNNING(host-silent: c)`: 24, not
/// 20. A controller fake serves the silent state (G10: this is not the real tunnel, which is the host acceptance's).
class WaitHostSilent24Test {
    @Test
    void deadlineWhileTicketIsHostSilent_is24() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("a", at -> served(Verdict.Running.running("tunnel-down")));
        var result = run(spec(MINUTE.multipliedBy(10), "a"), time, reads);

        assertThat(result.code()).isEqualTo(24);
        assertThat(result.outcome()).isEqualTo(WaitOutcome.HOST_SILENT);
        assertThat(time.elapsed()).isEqualTo(Duration.ofMinutes(10));
        assertThat(result.subjects().getFirst().verdict().map(Verdict::text).or("none")).isEqualTo("RUNNING(host-silent: tunnel-down)");
    }

    @Test
    void deadlineWhileTicketIsOnlyWaiting_is20() {
        var time = new FakeTime();
        var result = run(spec(MINUTE.multipliedBy(10), "a"), time, new ScriptedReads(time).ticket("a", at -> noVerdictYet()));

        assertThat(result.code()).isEqualTo(20);
        assertThat(result.outcome()).isEqualTo(WaitOutcome.DEADLINE);
    }

    @Test
    void silentThenServed_beforeTheDeadline_returnsTheRecordsCode() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("a",
                                                   at -> at.toSeconds() < 240
                                                         ? served(Verdict.Running.running("tunnel-down"))
                                                         : served(Verdict.Passed.passed()));
        var result = run(spec(MINUTE.multipliedBy(10), "a"), time, reads);

        assertThat(result.code()).isZero();
    }

    @Test
    void oneSilentOfSeveral_makesTheDeadline24() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("a", at -> noVerdictYet()).ticket("b", at -> served(Verdict.Running.running("c")));
        var result = run(spec(MINUTE.multipliedBy(5), "a", "b"), time, reads);

        assertThat(result.code()).isEqualTo(24);
    }

    @Test
    void atTheDeadline_eachSubjectIsNamedByItsOwnState_theSilentOneHostSilent_theWaitingOneDeadline() {
        var time = new FakeTime();
        var reads = new ScriptedReads(time).ticket("a", at -> noVerdictYet()).ticket("b", at -> served(Verdict.Running.running("c")));
        var result = run(spec(MINUTE.multipliedBy(5), "a", "b"), time, reads);

        assertThat(result.subjects().get(0).outcome()).isEqualTo(WaitOutcome.DEADLINE);
        assertThat(result.subjects().get(1).outcome()).isEqualTo(WaitOutcome.HOST_SILENT);
    }

    /// #329 (CTO ruling): `OVERDUE(host-silent)` ends the wait at once as a named outcome, so no waiter hangs on a row the controller has not yet written `LOST`.
    @Test
    void anOverdueTicket_endsTheWaitAtOnce_namedOverdue_25() {
        var time = new FakeTime();
        var result = run(spec(MINUTE.multipliedBy(10), "a"), time, new ScriptedReads(time).ticket("a", at -> served(Verdict.Overdue.overdue())));

        assertThat(result.code()).isEqualTo(25);
        assertThat(result.outcome()).isEqualTo(WaitOutcome.OVERDUE);
        assertThat(time.elapsed()).as("it did not wait for the deadline").isLessThan(Duration.ofMinutes(1));
    }
}
