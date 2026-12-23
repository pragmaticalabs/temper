package org.pragmatica.temper.v2.controller;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;

class BookingModeCoreTest {
    @Test
    void killsTooMany_needsFiftyRuns_andMoreThanTwoPercent() {
        assertThat(BookingMode.killsTooMany(49, 49)).isFalse();
        assertThat(BookingMode.killsTooMany(50, 1)).as("exactly 2 %").isFalse();
        assertThat(BookingMode.killsTooMany(50, 2)).isTrue();
        assertThat(BookingMode.killsTooMany(51, 2)).isTrue();
        assertThat(BookingMode.killsTooMany(100, 2)).as("exactly 2 %").isFalse();
    }

    @Test
    void bookingMode_readsItsOwnTexts_only() {
        for (var mode : BookingMode.values()) {
            assertThat(BookingMode.bookingMode(mode.text())).isEqualTo(Option.some(mode));
        }

        assertThat(BookingMode.bookingMode("ON")).isEqualTo(Option.none());
        assertThat(BookingMode.UNSET).isEqualTo(BookingMode.SHADOW);
    }
}
