package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;

import static org.assertj.core.api.Assertions.assertThat;

/// G-c (C-S2-WP3-GAPS): the agent's offer-refusal spellings are rows of S1's `RefusalReason` table, the one source.
class RefusalReasonAgentSpellingsTest {
    @Test
    void theAdoptedSpellingsAreInTheTable() {
        assertThat(RefusalReason.NO_RUN_DEADLINE.text()).isEqualTo("no-run-deadline");
        assertThat(RefusalReason.EXCLUSIVE_NEEDS_EMPTY_BOOK.text()).isEqualTo("exclusive-needs-empty-book");
        assertThat(RefusalReason.NON_POSITIVE_BUDGET.text()).isEqualTo("non-positive-budget");
        assertThat(RefusalReason.OVER_HEADROOM.text()).isEqualTo("over-headroom");
        assertThat(RefusalReason.ID_IN_BOOK.text()).isEqualTo("id-in-book");
    }

    @Test
    void theAdoptedSpellingsParseBackToTheirRows() {
        for (var reason : RefusalReason.values()) {
            assertThat(RefusalReason.refusalReason(reason.text()).unwrap()).isEqualTo(reason);
        }
    }
}
