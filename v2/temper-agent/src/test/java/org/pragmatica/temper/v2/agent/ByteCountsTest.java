package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.guard.GuardTerms;
import org.pragmatica.temper.v2.agent.seam.ByteCounts;

import static org.assertj.core.api.Assertions.assertThat;

/// The one non-negativity check, called directly: it reads the record's components (names and number), the `long` inside an
/// `Option`, zero as a count, and a call that has fewer values than the record has components.
class ByteCountsTest {
    private static String refusal(Object... values) {
        return ByteCounts.check(GuardTerms.class, values).fold(cause -> cause.message(), _ -> "accepted");
    }

    @Test
    void aBaselineIsAccepted() {
        assertThat(refusal(1L, 2L, Option.some(3L), 4L, "/work", List.of())).isEqualTo("accepted");
    }

    @Test
    void zeroAndAnUnknownOverlapAreAccepted() {
        assertThat(refusal(0L, 0L, Option.none(), 0L, "/work", List.of())).isEqualTo("accepted");
        assertThat(refusal(0L, 0L, Option.some(0L), 0L, "/work", List.of())).isEqualTo("accepted");
    }

    @Test
    void everyNegativeComponentIsNamedInComponentOrder() {
        assertThat(refusal(-1L, 2L, Option.some(-3L), -4L, "/work", List.of())).isEqualTo("A byte count cannot be negative: GuardTerms.arcCap, GuardTerms.overlap, GuardTerms.diskFloor");
    }

    @Test
    void aComponentWithNoValueInTheCallIsRefused() {
        assertThat(refusal(1L, 2L, Option.some(3L))).contains("GuardTerms.diskFloor").contains("GuardTerms.workspace");
    }
}
