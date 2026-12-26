package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.UsualRun;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#625: the hint is made only for a median above 70 % of the deadline.
class UsualRunTest {
    @Test
    void aMedianAbove70PercentOfTheDeadline_carriesBothNumbers() {
        assertThat(UsualRun.nearDeadline(4_260.4, 5_400, false)).isEqualTo(Option.some(UsualRun.usualRun(4_260, 5_400, false)));
        assertThat(UsualRun.nearDeadline(5_400, 5_400, true)).isEqualTo(Option.some(UsualRun.usualRun(5_400, 5_400, true)));
    }

    @ParameterizedTest
    @CsvSource({"3780", "3779", "60"})
    void aMedianAt70PercentOrBelow_givesNone(double median) {
        assertThat(UsualRun.nearDeadline(median, 5_400, false)).isEqualTo(Option.none());
    }
}
