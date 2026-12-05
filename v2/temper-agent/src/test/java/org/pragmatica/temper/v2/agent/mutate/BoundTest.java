package org.pragmatica.temper.v2.agent.mutate;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.mutate.Bound.Reading;

import static org.assertj.core.api.Assertions.assertThat;

/// MU7 (D1302-1304), FI26's verdict logic: the bound is CPU, not wall time. The 16-core neighbour itself is the host's
/// `ContendedMutantNotTimeoutTest`; this pins the decision that test relies on.
class BoundTest {
    private static final long S = 1_000_000L;

    private static Bound control(long cpuSeconds, long wallSeconds) {
        return Bound.bound(cpuSeconds * S, wallSeconds * 1000).unwrap();
    }

    @Test
    void aMutantSlowOnTheWallButLightOnCpuIsNotATimeout() {
        // 4 s of wall against a 1 s control is starvation by a neighbour, not a loop: CPU is 1.1 s.
        assertThat(control(1, 1).read(1_100_000L, 4000)).isEqualTo(Reading.WITHIN);
    }

    @Test
    void threeTimesTheControlAloneIsNotEnoughBelowTenSecondsOfCpu() {
        assertThat(control(1, 1).read(9_999_999L, 2000)).isEqualTo(Reading.WITHIN);
        assertThat(control(1, 1).read(10 * S, 2000)).isEqualTo(Reading.TIMEOUT);
    }

    @Test
    void exactlyThreeTimesTheControlIsWithinAndOneMicrosecondMoreIsATimeout() {
        assertThat(control(5, 5).read(15 * S, 6000)).isEqualTo(Reading.WITHIN);
        assertThat(control(5, 5).read(15 * S + 1, 6000)).isEqualTo(Reading.TIMEOUT);
    }

    @Test
    void aStarvedMutantPastTenTimesTheControlWallIsTimeoutWall() {
        assertThat(control(1, 1).read(500_000L, 10_001)).isEqualTo(Reading.TIMEOUT_WALL);
    }

    @Test
    void exactlyTenTimesTheControlWallIsStillWithin() {
        assertThat(control(1, 1).read(500_000L, 10_000)).isEqualTo(Reading.WITHIN);
    }

    @Test
    void cpuTimeoutIsADetectionAndWinsOverTheWallCap() {
        assertThat(control(1, 1).read(30 * S, 20_000)).isEqualTo(Reading.TIMEOUT);
    }

    @Test
    void aControlWithoutWallTimeCannotBoundAnything() {
        assertThat(Bound.bound(S, 0).isFailure()).isTrue();
        assertThat(Bound.bound(-1, 1000).isFailure()).isTrue();
    }

    @Test
    void aHugeControlDoesNotOverflowTheFactor() {
        assertThat(Bound.bound(Long.MAX_VALUE / 2, 1000).unwrap().read(Long.MAX_VALUE, 1000)).isEqualTo(Reading.WITHIN);
    }
}
