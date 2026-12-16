package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Pins the relational statistic of `SlotFillIndependentOfQueueLengthHttpTest` on recorded sample sets (no controller, no clock).
class SlotFillStatisticTest {
    /// The exact samples of run w374-10 (#394): one stalled sample at N=200 (1669 ms) failed the old absolute max bound.
    private static final List<Long> ISSUE_394_AT_ONE = List.of(380L, 289L, 395L, 382L, 399L, 330L, 288L, 398L, 331L, 409L, 524L, 467L, 328L, 296L, 434L);
    private static final List<Long> ISSUE_394_AT_TWO_HUNDRED = List.of(459L, 586L, 437L, 472L, 1669L, 556L, 686L, 805L, 715L, 968L, 711L, 619L, 544L, 704L, 631L);
    /// The recorded convoy mutant runs: cnvb-red1 (the weakest: median difference 771 ms, p90 1311 ms) and cnvc-redold (p90 1580 ms, median 1254 ms).
    private static final List<Long> CNVB_AT_ONE = List.of(393L, 374L, 321L, 254L, 361L, 253L, 425L, 243L, 377L, 271L, 373L, 407L, 233L, 254L, 303L);
    private static final List<Long> CNVB_AT_TWO_HUNDRED = List.of(1626L, 1650L, 1686L, 1734L, 1056L, 1718L, 940L, 905L, 1092L, 1081L, 1050L, 1110L, 1012L, 1664L, 975L);
    private static final List<Long> CNVC_AT_ONE = List.of(289L, 335L, 325L, 353L, 323L, 272L, 359L, 342L, 377L, 239L, 400L, 298L, 240L, 255L, 252L);
    private static final List<Long> CNVC_AT_TWO_HUNDRED = List.of(1978L, 1162L, 1432L, 1163L, 1037L, 1159L, 1805L, 1583L, 1577L, 1065L, 1892L, 976L, 1766L, 1928L, 1957L);
    /// The noisiest organic run on record by p90 difference (key-full1: 444 ms; w374-10 is 501 ms by the sorted p90).
    private static final List<Long> KEY_AT_ONE = List.of(328L, 303L, 371L, 295L, 333L, 330L, 430L, 265L, 369L, 377L, 291L, 333L, 286L, 406L, 394L);
    private static final List<Long> KEY_AT_TWO_HUNDRED = List.of(850L, 671L, 561L, 704L, 568L, 989L, 614L, 564L, 485L, 430L, 581L, 789L, 783L, 672L, 741L);

    @Test
    void issue394Samples_withOneStalledFill_passTheRelationalCriteria() {
        assertThat(SlotFillStatistic.violations(ISSUE_394_AT_ONE, ISSUE_394_AT_TWO_HUNDRED)).isEmpty();
    }

    @Test
    void noisyOrganicRun_passes() {
        assertThat(SlotFillStatistic.violations(KEY_AT_ONE, KEY_AT_TWO_HUNDRED)).isEmpty();
    }

    @Test
    void recordedConvoyMutants_failOnTheDifferencesAlone() {
        var weakest = SlotFillStatistic.violations(CNVB_AT_ONE, CNVB_AT_TWO_HUNDRED);
        var strongest = SlotFillStatistic.violations(CNVC_AT_ONE, CNVC_AT_TWO_HUNDRED);

        assertThat(weakest).hasSize(2).allMatch(message -> message.contains("difference"));
        assertThat(strongest).hasSize(2).allMatch(message -> message.contains("difference"));
    }

    @Test
    void sampleBeyondTenTimesTheSmallNTail_tripsTheHangGuardOnly() {
        var hung = List.of(400L, 410L, 420L, 430L, 440L, 450L, 460L, 470L, 480L, 490L, 500L, 510L, 520L, 530L, 9000L);
        var violations = SlotFillStatistic.violations(ISSUE_394_AT_ONE, hung);

        assertThat(violations).hasSize(1);
        assertThat(violations.getFirst()).startsWith("hang guard");
    }
}
