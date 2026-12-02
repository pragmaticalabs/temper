package org.pragmatica.temper.v2.protocol;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// EMPTY is reachable (rule 5): rc=0, a non-empty manifest and no testcase. Without rule 5 the same record reads
/// FAILED(missing-classes).
class EmptyOrderTest {
    private static String verdictOf(Rec rec) {
        return VerdictRules.verdict(rec.build()).unwrap().text();
    }

    @Test
    void zeroTestcasesWithManifest_readsEmpty() {
        assertThat(verdictOf(Rec.rec().testcases(0, 0).manifest(Set.of("A"), Set.of()))).isEqualTo("EMPTY");
    }

    @Test
    void zeroTestcasesWithoutManifest_isNotEmpty() {
        assertThat(verdictOf(Rec.rec().testcases(0, 0))).isEqualTo("PASSED");
    }

    @Test
    void nonZeroRcWithZeroTestcases_isNotEmpty() {
        assertThat(verdictOf(Rec.rec().exited(2).testcases(0, 0).manifest(Set.of("A"), Set.of()))).isEqualTo("FAILED(rc)");
    }
}
