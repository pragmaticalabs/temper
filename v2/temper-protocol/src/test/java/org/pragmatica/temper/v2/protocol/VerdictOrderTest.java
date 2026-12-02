package org.pragmatica.temper.v2.protocol;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.some;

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

    /// Rules 5 and 6 are disjoint for a well-formed Counts (0 testcases cannot have a failure); the malformed Counts
    /// (0 testcases, 1 failed) is the only record that matches both.
    @Test
    void rule5BeforeRule6() {
        var record = Rec.rec().testcases(0, 1).manifest(Set.of("A"), Set.of("A")).build();

        assertThat(verdictOf(record)).isEqualTo("EMPTY");
        assertThat(ruleOf(record)).isEqualTo(5);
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
}
