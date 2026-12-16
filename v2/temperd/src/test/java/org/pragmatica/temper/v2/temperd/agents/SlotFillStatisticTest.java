package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Pins the relational statistic of `SlotFillIndependentOfQueueLengthHttpTest` on recorded sample sets (no controller, no clock).
class SlotFillStatisticTest {
    /// The exact samples of run w374-10 (#394): one stalled sample at N=200 (1669 ms) failed the old absolute max bound.
    private static final List<Long> ISSUE_394_AT_ONE = List.of(380L, 289L, 395L, 382L, 399L, 330L, 288L, 398L, 331L, 409L, 524L, 467L, 328L, 296L, 434L);
    private static final List<Long> ISSUE_394_AT_TWO_HUNDRED = List.of(459L, 586L, 437L, 472L, 1669L, 556L, 686L, 805L, 715L, 968L, 711L, 619L, 544L, 704L, 631L);
    /// A convoy: the fill cost scales with N, every sample at N=200 is about 1.5 s above its N=1 counterpart (about 8 ms per queued ticket).
    private static final List<Long> CONVOY_AT_TWO_HUNDRED = List.of(1980L, 2010L, 1950L, 2100L, 1990L, 2050L, 1930L, 2020L, 2080L, 1960L, 2000L, 2040L, 1940L, 2060L, 2030L);

    @Test
    void issue394Samples_withOneStalledFill_passTheRelationalCriteria() {
        assertThat(SlotFillStatistic.violations(ISSUE_394_AT_ONE, ISSUE_394_AT_TWO_HUNDRED)).isEmpty();
    }

    @Test
    void convoyScaledWithQueueLength_failsOnTheP90AndMedianDifferencesAlone() {
        var violations = SlotFillStatistic.violations(ISSUE_394_AT_ONE, CONVOY_AT_TWO_HUNDRED);

        assertThat(violations).hasSize(2);
        assertThat(violations).allMatch(message -> message.contains("difference"));
    }

    @Test
    void sampleBeyondTenTimesTheSmallNTail_tripsTheHangGuardOnly() {
        var hung = List.of(400L, 410L, 420L, 430L, 440L, 450L, 460L, 470L, 480L, 490L, 500L, 510L, 520L, 530L, 9000L);
        var violations = SlotFillStatistic.violations(ISSUE_394_AT_ONE, hung);

        assertThat(violations).hasSize(1);
        assertThat(violations.getFirst()).startsWith("hang guard");
    }
}
