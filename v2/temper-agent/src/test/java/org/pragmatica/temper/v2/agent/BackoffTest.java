package org.pragmatica.temper.v2.agent;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.entry.Backoff;

import static org.assertj.core.api.Assertions.assertThat;

/// Design 5.1: poll every 5 s; reconnection backs off 5-60 s with jitter. The curve itself is a marked guess (doubling from 5 s,
/// up to half again as long with the jitter, never past 60 s); the bounds are the design's.
class BackoffTest {
    @Test
    void afterSuccess_isTheFiveSecondPeriod() {
        assertThat(Backoff.afterSuccess()).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void afterFailures_doublesFromFiveSeconds_andStopsAtSixty() {
        assertThat(Backoff.afterFailures(1, 0)).isEqualTo(Duration.ofSeconds(5));
        assertThat(Backoff.afterFailures(2, 0)).isEqualTo(Duration.ofSeconds(10));
        assertThat(Backoff.afterFailures(3, 0)).isEqualTo(Duration.ofSeconds(20));
        assertThat(Backoff.afterFailures(4, 0)).isEqualTo(Duration.ofSeconds(40));
        assertThat(Backoff.afterFailures(5, 0)).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void jitter_lengthensTheWait_withinTheBounds() {
        assertThat(Backoff.afterFailures(1, 0.5)).isEqualTo(Duration.ofMillis(6250));
        assertThat(Backoff.afterFailures(1, 0.5)).isGreaterThan(Backoff.afterFailures(1, 0));
    }

    @Test
    void everyDelay_staysBetweenFiveAndSixtySeconds() {
        for (int failures = 1; failures <= 200; failures++) {
            for (double jitter = 0; jitter < 1; jitter += 0.125) {
                assertThat(Backoff.afterFailures(failures, jitter)).isBetween(Duration.ofSeconds(5), Duration.ofSeconds(60));
            }
        }
    }
}
