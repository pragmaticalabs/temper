package org.pragmatica.temper.v2.agent;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.guard.GuardTerms;

import static org.assertj.core.api.Assertions.assertThat;

/// Every byte count of the guard terms is refused when negative (the reserve guard's clamps assume `overlap >= 0`): the parse
/// is the factory, one case per field, plus the boundary zero, which every field accepts.
class GuardTermsTest {
    private static final long CAP = 8_192_000;
    private static final long RESERVE = 1_000_000;
    private static final long FLOOR = 10_000;

    @Test
    void aNegativeArcCapIsRefused() {
        assertThat(GuardTerms.guardTerms(-1, RESERVE, Option.some(0L), FLOOR, "/work").isFailure()).isTrue();
    }

    @Test
    void aNegativeReserveIsRefused() {
        assertThat(GuardTerms.guardTerms(CAP, -1, Option.some(0L), FLOOR, "/work").isFailure()).isTrue();
    }

    @Test
    void aNegativeOverlapIsRefused() {
        assertThat(GuardTerms.guardTerms(CAP, RESERVE, Option.some(-1L), FLOOR, "/work").isFailure()).isTrue();
    }

    @Test
    void aNegativeDiskFloorIsRefused() {
        assertThat(GuardTerms.guardTerms(CAP, RESERVE, Option.some(0L), -1, "/work").isFailure()).isTrue();
    }

    @Test
    void zeroInEveryByteFieldIsAccepted() {
        assertThat(GuardTerms.guardTerms(0, 0, Option.some(0L), 0, "/work").isSuccess()).isTrue();
    }

    @Test
    void anUnknownOverlapIsAccepted() {
        assertThat(GuardTerms.guardTerms(CAP, RESERVE, Option.none(), FLOOR, "/work").isSuccess()).isTrue();
    }

    @Test
    void theRefusalNamesTheField() {
        var refused = GuardTerms.guardTerms(CAP, RESERVE, Option.some(-1L), FLOOR, "/work");

        String message = refused.fold(cause -> cause.message(), _ -> "accepted");

        assertThat(message).contains("overlap");
    }
}
