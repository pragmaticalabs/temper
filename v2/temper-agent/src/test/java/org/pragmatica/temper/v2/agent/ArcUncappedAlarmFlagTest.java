package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.guard.ArcGuard;
import org.pragmatica.temper.v2.agent.guard.GuardReading;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// AD2 (D749-752): zfs_arc_max 0 or above arc_cap sets the alarm arc-uncapped and the flag H=0 (`headroomZero`). Runs as a
/// unit test over fake files. It checks those two flags only; that H=0 refuses every offer is WP5's, where the
/// "refuses all" test belongs (C-S2-HOSTREAD M3: a test's name claims only what the test reaches).
class ArcUncappedAlarmFlagTest {
    private static final long RESERVE = 1_000_000_000L;

    private static GuardReading readWithParam(Path root, String param) {
        var host = GuardFixture.zfs(GuardFixture.host(root, 20_000, 3000), param, 4_096_000);

        return GuardFixture.readOk(host, GuardFixture.terms(RESERVE, Option.some(0L)));
    }

    @Test
    void anUnlimitedParameterRaisesTheAlarmAndZeroesH(@TempDir Path root) {
        var reading = readWithParam(root, "0");

        assertThat(reading.alarms()).containsExactly(Alarm.ARC_UNCAPPED);
        assertThat(reading.headroomZero()).isTrue();
    }

    @Test
    void aParameterAboveTheCapRaisesTheAlarm(@TempDir Path root) {
        var reading = readWithParam(root, String.valueOf(GuardFixture.ARC_CAP + 1));

        assertThat(reading.alarms()).containsExactly(Alarm.ARC_UNCAPPED);
        assertThat(reading.headroomZero()).isTrue();
    }

    @Test
    void aParameterAtTheCapIsQuiet(@TempDir Path root) {
        var reading = readWithParam(root, String.valueOf(GuardFixture.ARC_CAP));

        assertThat(reading.alarms()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
    }

    @Test
    void aParameterOfOneByteIsACapAndQuiet(@TempDir Path root) {
        var reading = readWithParam(root, "1");

        assertThat(reading.alarms()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
    }

    @Test
    void aNegativeParameterRefusesTheReadInsteadOfPassingAsCapped(@TempDir Path root) {
        var host = GuardFixture.zfs(GuardFixture.host(root, 20_000, 3000), "-1", 4_096_000);

        assertThat(GuardFixture.read(host, GuardFixture.terms(RESERVE, Option.some(0L)), GuardFixture.PLENTY).isFailure()).isTrue();
    }

    @Test
    void aNegativeArcSizeRefusesTheRead(@TempDir Path root) {
        var host = GuardFixture.zfs(GuardFixture.host(root, 20_000, 3000), String.valueOf(GuardFixture.ARC_CAP), -1);

        assertThat(GuardFixture.read(host, GuardFixture.terms(RESERVE, Option.some(0L)), GuardFixture.PLENTY).isFailure()).isTrue();
    }

    @Test
    void aNegativeReadingIsRefusedAtTheConstructorToo() {
        assertThatThrownBy(() -> new ArcGuard.ArcReading(-1, 0)).hasMessageContaining("parameter");
        assertThatThrownBy(() -> new ArcGuard.ArcReading(0, -1)).hasMessageContaining("size");
    }

    @Test
    void aParameterBelowTheCapIsQuiet(@TempDir Path root) {
        var reading = readWithParam(root, String.valueOf(GuardFixture.ARC_CAP - 1));

        assertThat(reading.alarms()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
    }

    @Test
    void aHostWithoutTheZfsModuleHasNoArcGuard(@TempDir Path root) {
        var reading = GuardFixture.readOk(GuardFixture.host(root, 20_000, 3000), GuardFixture.terms(RESERVE, Option.some(0L)));

        assertThat(reading.alarms()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
    }

    @Test
    void sizeAboveTheCapAloneIsNotThisAlarmButIsCountedAsUncharged(@TempDir Path root) {
        // size 10,000,000 > cap 8,192,000 with a valid parameter: only min(size, cap) is subtracted, so the overshoot stays in
        // pinned_uncharged: 24,576,000 - 8,192,000 - 2,048,000 (uncharged reclaimable, overlap 0) = 14,336,000
        var host = GuardFixture.zfs(GuardFixture.host(root, 20_000, 3000), String.valueOf(GuardFixture.ARC_CAP), 10_000_000);
        var reading = GuardFixture.readOk(host, GuardFixture.terms(RESERVE, Option.some(0L)));

        assertThat(reading.alarms()).isEmpty();
        assertThat(reading.reserveUsed()).isEqualTo(14_336_000);
    }

    @Test
    void anUnparsableParameterRefusesTheReadInsteadOfPassingAsCapped(@TempDir Path root) {
        var host = GuardFixture.zfs(GuardFixture.host(root, 20_000, 3000), "lots", 4_096_000);

        assertThat(GuardFixture.read(host, GuardFixture.terms(RESERVE, Option.some(0L)), GuardFixture.PLENTY).isFailure()).isTrue();
    }

    @Test
    void aZfsHostWhoseArcstatsHasNoSizeRefusesTheRead(@TempDir Path root) {
        var host = GuardFixture.host(root, 20_000, 3000)
                               .file(HostPath.ARC_MAX.path(), GuardFixture.ARC_CAP + "\n")
                               .file(HostPath.ARCSTATS.path(), "13 1 0x01 123 33456 1234 5678\nname type data\nhits 4 1000\n");

        assertThat(GuardFixture.read(host, GuardFixture.terms(RESERVE, Option.some(0L)), GuardFixture.PLENTY).isFailure()).isTrue();
    }
}
