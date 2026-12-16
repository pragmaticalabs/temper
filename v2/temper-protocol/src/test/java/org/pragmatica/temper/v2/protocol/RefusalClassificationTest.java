package org.pragmatica.temper.v2.protocol;

import java.util.EnumMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.protocol.spec.RefusalReason.*;

/// #407: every `RefusalReason` is in exactly one class, spec-level (sealed at the first refusal), version-bound (sealed once every ACTIVE host refused at its version, C-352b) or host-level
/// (neither: re-queued). The expected table is explicit, so a reclassification is a visible change to this test. That a NEW constant must be classified is enforced by javac (the two
/// switches in `RefusalReason` have no `default`), not by a test.
class RefusalClassificationTest {
    private enum Kind { SPEC_LEVEL, VERSION_BOUND, HOST_LEVEL }

    private static Map<RefusalReason, Kind> expected() {
        var table = new EnumMap<RefusalReason, Kind>(RefusalReason.class);

        for (var reason : new RefusalReason[]{RAW_SELECTOR, RAW_REPO_LOCAL, REPEATED_TEST_GOAL, WHITESPACE_ARGUMENT, UNKNOWN_ARGUMENT, NO_PHASE_OR_GOAL, NO_RUN_DEADLINE}) {
            table.put(reason, Kind.SPEC_LEVEL);
        }
        for (var reason : new RefusalReason[]{RUN_DEADLINE_OVER_MAX, NET_ISOLATED_UNSUPPORTED}) {
            table.put(reason, Kind.VERSION_BOUND);
        }
        for (var reason : new RefusalReason[]{BUDGET_OVER_SCORE_BOUND, EXCLUSIVE_NEEDS_EMPTY_BOOK, NON_POSITIVE_BUDGET, OVER_HEADROOM, ID_IN_BOOK, DISK_LOW, AGENT_FAILED, PREFLIGHT_UNDECIDED}) {
            table.put(reason, Kind.HOST_LEVEL);
        }
        return table;
    }

    private static Kind actual(RefusalReason reason) {
        return reason.specLevel()
               ? Kind.SPEC_LEVEL
               : reason.versionBound() ? Kind.VERSION_BOUND : Kind.HOST_LEVEL;
    }

    @Test
    void theExpectedTable_namesEveryConstant() {
        assertThat(expected().keySet()).containsExactlyInAnyOrder(RefusalReason.values());
    }

    @Test
    void everyReason_isInTheClassTheTableNames() {
        for (var reason : RefusalReason.values()) {
            assertThat(actual(reason)).as(reason.text()).isEqualTo(expected().get(reason));
        }
    }

    @Test
    void noReason_isBothSpecLevelAndVersionBound() {
        for (var reason : RefusalReason.values()) {
            assertThat(reason.specLevel() && reason.versionBound()).as(reason.text()).isFalse();
        }
    }
}
