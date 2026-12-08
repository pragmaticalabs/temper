package org.pragmatica.temper.v2.agent;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.book.Refusal;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;

import static org.assertj.core.api.Assertions.assertThat;

/// G-c (C-S2-WP3-GAPS): the agent's refusal reasons are spelled once, in S1's `RefusalReason` table.
class RefusalSpellingsInS1TableTest {
    @Test
    void everyRefusalTextIsTheTextOfItsRowInS1sTable() {
        for (var refusal : Refusal.values()) {
            assertThat(RefusalReason.refusalReason(refusal.reason().text()).unwrap()).as(refusal.name()).isEqualTo(refusal.reason());
        }
    }

    @Test
    void theSpellingsAreTheAdoptedOnes() {
        assertThat(Arrays.stream(Refusal.values()).map(refusal -> refusal.reason().text()).toList())
                .containsExactly("no-run-deadline", "run-deadline-over-max", "exclusive-needs-empty-book", "non-positive-budget", "budget-over-score-bound", "over-headroom", "id-in-book", "net-isolated-unsupported");
    }
}
