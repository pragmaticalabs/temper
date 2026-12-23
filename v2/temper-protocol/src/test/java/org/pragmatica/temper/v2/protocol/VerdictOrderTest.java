package org.pragmatica.temper.v2.protocol;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.some;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import static org.pragmatica.lang.Option.none;

/// VR1's first-match-wins order: one record per pair of adjacent rules, matching BOTH, so swapping the pair changes the
/// verdict. Pair (1,2) is disjoint by their predicates (refused vs stopped), so its case pins rule 1 against a cancel flag.
class VerdictOrderTest {
    private static String verdictOf(TicketRecord record) {
        return VerdictRules.verdict(record).unwrap().text();
    }

    private static int ruleOf(TicketRecord record) {
        return VerdictRules.firstMatch(record).unwrap().rule();
    }

    @Test
    void rule1BeforeRule2() {
        var record = Rec.rec().exit(Exit.Refused.refused(RefusalReason.RAW_SELECTOR)).cancel(true).build();

        assertThat(verdictOf(record)).isEqualTo("REFUSED(raw-selector)");
        assertThat(ruleOf(record)).isEqualTo(1);
    }

    @Test
    void rule2BeforeRule3() {
        var record = Rec.rec().exit(Exit.Stopped.stopped("SIGTERM").unwrap()).rc(some(0)).cancel(true).window(WindowKills.HOST_OOM).build();

        assertThat(verdictOf(record)).isEqualTo("CANCELLED");
        assertThat(ruleOf(record)).isEqualTo(2);
    }

    @Test
    void rule3BeforeRule4() {
        var record = Rec.rec().exit(Exit.Timeout.timeout()).window(WindowKills.HOST_OOM).build();

        assertThat(verdictOf(record)).isEqualTo("LOST(host-oom)");
        assertThat(ruleOf(record)).isEqualTo(3);
    }

    @Test
    void rule4BeforeRule5() {
        var record = Rec.rec().exit(Exit.Timeout.timeout()).rc(some(0)).testcases(0, 0).manifest(Set.of("A"), Set.of()).build();

        assertThat(verdictOf(record)).isEqualTo("FAILED(timeout)");
        assertThat(ruleOf(record)).isEqualTo(4);
    }

    /// Rules 5 and 6 cannot match one record: `Counts` allows only `failed <= testcases` (PluginCountInvariantTest), so a run
    /// of 0 testcases has no failure and a run with a failure has a testcase. Their order is therefore not observable and the
    /// swap of the pair is an equivalent mutant (S1.md's "8 swap mutants" are 6 killable + swap12 and swap56 equivalent).
    /// This case pins the disjointness for every well-formed Counts, which is what the stage row can honestly demand.
    @Test
    void rule5AndRule6_areDisjointForEveryWellFormedCounts() {
        for (var testcases = 0; testcases <= 3; testcases++) {
            for (var failed = 0; failed <= testcases; failed++) {
                var record = Rec.rec().testcases(testcases, failed).manifest(Set.of("A"), Set.of("A")).build();
                var expected = testcases == 0 ? 5 : failed > 0 ? 6 : 9;

                assertThat(ruleOf(record)).as(testcases + " testcases, " + failed + " failed").isEqualTo(expected);
            }
        }
    }

    @Test
    void rule6BeforeRule7() {
        var record = Rec.rec().exited(1).testcases(2, 1).build();

        assertThat(verdictOf(record)).isEqualTo("FAILED(tests)");
        assertThat(ruleOf(record)).isEqualTo(6);
    }

    /// The breaking input of S1: rc != 0 with 0 testcases and a non-empty manifest reads FAILED(rc), not EMPTY or
    /// missing-classes.
    @Test
    void rule7BeforeRule8() {
        var record = Rec.rec().exited(1).testcases(0, 0).manifest(Set.of("A"), Set.of()).build();

        assertThat(verdictOf(record)).isEqualTo("FAILED(rc)");
        assertThat(ruleOf(record)).isEqualTo(7);
    }

    @Test
    void rule8BeforeRule9() {
        var record = Rec.rec().testcases(1, 0).manifest(Set.of("A", "B"), Set.of("A")).build();

        assertThat(verdictOf(record)).isEqualTo("FAILED(missing-classes)");
        assertThat(ruleOf(record)).isEqualTo(8);
    }

    @Test
    void rule9LastAndOnlyForExitedZero() {
        assertThat(verdictOf(Rec.rec().build())).isEqualTo("PASSED");
        assertThat(ruleOf(Rec.rec().build())).isEqualTo(9);
    }

    /// #563: the agent stops a cancelled unit and reads it after systemd unloaded it, so its exit is a lost one; the cancel, not the loss, is what ended it.
    @ParameterizedTest
    @EnumSource(LostReason.class)
    void cancelFlagWithALostRun_isCancelled_andWithoutItStaysLost(LostReason reason) {
        var record = Rec.rec().exit(Exit.Lost.lost(reason)).rc(none()).cancel(true).build();

        assertThat(verdictOf(record)).isEqualTo("CANCELLED");
        assertThat(ruleOf(record)).isEqualTo(2);
        assertThat(verdictOf(Rec.rec().exit(Exit.Lost.lost(reason)).rc(none()).build())).isEqualTo("LOST(" + reason.text() + ")");
    }

    /// vr_can_stop: the cancel flag only counts for a unit that was stopped or lost; a finished run keeps its own verdict.
    @Test
    void cancelFlagWithAFinishedRun_isNotCancelled() {
        assertThat(verdictOf(Rec.rec().cancel(true).build())).isEqualTo("PASSED");
        assertThat(verdictOf(Rec.rec().exited(1).cancel(true).build())).isEqualTo("FAILED(rc)");
    }

    /// vr_l_order: the exit's own lost(reason) is rule 3's first clause; a window never replaces it.
    @Test
    void lostExitBeforeWindow() {
        var record = Rec.rec().exit(Exit.Lost.lost(LostReason.SIGNAL)).rc(none()).window(WindowKills.DOCKER_RESTART).build();
        assertThat(verdictOf(record)).isEqualTo("LOST(signal)");
        assertThat(ruleOf(record)).isEqualTo(3);
    }
}
