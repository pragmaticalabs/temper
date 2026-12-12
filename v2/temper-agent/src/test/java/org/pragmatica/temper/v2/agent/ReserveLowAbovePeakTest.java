package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.guard.GuardReading;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// AD2 (D753-755) and the pinned-uncharged formula (D740ff). FI38: pinned uncharged at 0.9 and 1.01 of reserve (a fake
/// meminfo); above reserve the agent sets H=0 and raises reserve-low, at or below it nothing. Runs as a unit test over fake files
/// under the name of the S2.md 101 row (CTO ruling G9); the host row stays for later.
class ReserveLowAbovePeakTest {
    private static final long RESERVE_KB = 20_000;
    private static final long RESERVE = RESERVE_KB * 1024;

    private static GuardReading atKb(Path root, long usedKb) {
        return GuardFixture.readOk(GuardFixture.pinnedUncharged(root, usedKb), GuardFixture.terms(RESERVE, Option.some(0L)));
    }

    @Test
    void ninetyPercentOfReserveIsQuiet(@TempDir Path root) {
        var reading = atKb(root, 18_000);

        assertThat(reading.reserveUsed()).isEqualTo(18_000 * 1024);
        assertThat(reading.alarms()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
    }

    @Test
    void onePercentAboveReserveRaisesTheAlarmAndZeroesH(@TempDir Path root) {
        var reading = atKb(root, 20_200);

        assertThat(reading.reserveUsed()).isEqualTo(20_200 * 1024);
        assertThat(reading.alarms()).containsExactly(Alarm.RESERVE_LOW);
        assertThat(reading.headroomZero()).isTrue();
    }

    @Test
    void exactlyAtReserveIsQuiet(@TempDir Path root) {
        var reading = atKb(root, RESERVE_KB);

        assertThat(reading.alarms()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
    }

    @Test
    void oneKilobyteAboveReserveRaisesTheAlarm(@TempDir Path root) {
        assertThat(atKb(root, RESERVE_KB + 1).alarms()).containsExactly(Alarm.RESERVE_LOW);
    }

    @Test
    void eightyPercentOfReserveIsQuiet(@TempDir Path root) {
        assertThat(atKb(root, 16_000).alarms()).isEmpty();
    }

    @Test
    void theFormulaOnAZfsHostWithOverlapZero(@TempDir Path root) {
        // MemTotal-MemFree 80000 kB; root anon+file+kernel+sock 56000 kB; min(arc size 4000 kB, cap 8000 kB) = 4000 kB
        // uncharged 20000 kB = 20,480,000; uncharged KReclaimable = 3000 kB - 1000 kB charged slab = 2,048,000
        var host = GuardFixture.zfs(GuardFixture.host(root, 20_000, 3000), String.valueOf(GuardFixture.ARC_CAP), 4_096_000);

        assertThat(GuardFixture.readOk(host, GuardFixture.terms(RESERVE, Option.some(0L))).reserveUsed()).isEqualTo(18_432_000);
    }

    @Test
    void theOverlapIsAddedBackToTheReclaimableSubtraction(@TempDir Path root) {
        var host = GuardFixture.zfs(GuardFixture.host(root, 20_000, 3000), String.valueOf(GuardFixture.ARC_CAP), 4_096_000);

        assertThat(GuardFixture.readOk(host, GuardFixture.terms(RESERVE, Option.some(512_000L))).reserveUsed()).isEqualTo(18_944_000);
    }

    @Test
    void anOverlapAboveTheReclaimableBytesSubtractsNothing(@TempDir Path root) {
        // marked guess: overlap 5,000,000 > uncharged reclaimable 2,048,000 is clamped, not added back
        var host = GuardFixture.zfs(GuardFixture.host(root, 20_000, 3000), String.valueOf(GuardFixture.ARC_CAP), 4_096_000);

        assertThat(GuardFixture.readOk(host, GuardFixture.terms(RESERVE, Option.some(5_000_000L))).reserveUsed()).isEqualTo(20_480_000);
    }

    @Test
    void anUnknownOverlapUsesTheUpperBoundWhichIsUncharged(@TempDir Path root) {
        var host = GuardFixture.zfs(GuardFixture.host(root, 20_000, 3000), String.valueOf(GuardFixture.ARC_CAP), 4_096_000);

        assertThat(GuardFixture.readOk(host, GuardFixture.terms(RESERVE, Option.none())).reserveUsed()).isEqualTo(20_480_000);
    }

    @Test
    void withoutArcTheWholeUnchargedTermIsKept(@TempDir Path root) {
        // 24,576,000 uncharged, 2,048,000 uncharged reclaimable
        assertThat(GuardFixture.readOk(GuardFixture.host(root, 20_000, 3000), GuardFixture.terms(RESERVE, Option.some(0L))).reserveUsed())
                .isEqualTo(22_528_000);
    }

    @Test
    void reclaimableBelowTheChargedSlabIsClampedToZero(@TempDir Path root) {
        // marked guess: KReclaimable 500 kB < charged 1000 kB (a skew between reads) subtracts nothing
        assertThat(GuardFixture.readOk(GuardFixture.host(root, 20_000, 500), GuardFixture.terms(RESERVE, Option.some(0L))).reserveUsed())
                .isEqualTo(24_576_000);
    }

    @Test
    void aNegativeReclaimableWithAKnownOverlapSubtractsNothing(@TempDir Path root) {
        // C17 attack: KReclaimable 500 kB < charged 1000 kB gives -512,000 uncharged reclaimable; overlap 100,000 must not turn it into an addition
        assertThat(GuardFixture.readOk(GuardFixture.host(root, 20_000, 500), GuardFixture.terms(RESERVE, Option.some(100_000L))).reserveUsed())
                .isEqualTo(24_576_000);
    }

    @Test
    void anOverlapEqualToTheReclaimableBytesSubtractsNothing(@TempDir Path root) {
        // all 2,048,000 uncharged reclaimable bytes are ARC's (already taken off through min(arc, cap)): the figure is the upper bound less nothing
        assertThat(GuardFixture.readOk(GuardFixture.host(root, 20_000, 3000), GuardFixture.terms(RESERVE, Option.some(2_048_000L))).reserveUsed())
                .isEqualTo(24_576_000);
    }

    @Test
    void aMeminfoWithoutMemFreeRefusesTheRead(@TempDir Path root) {
        var host = GuardFixture.host(root, 20_000, 3000).file(HostPath.MEMINFO.path(), "MemTotal: 100000 kB\nKReclaimable: 3000 kB\n");

        assertThat(GuardFixture.read(host, GuardFixture.terms(RESERVE, Option.some(0L)), GuardFixture.PLENTY).isFailure()).isTrue();
    }

    @Test
    void aRootStatWithoutSockRefusesTheRead(@TempDir Path root) {
        var host = GuardFixture.host(root, 20_000, 3000)
                               .file(HostPath.ROOT_MEMORY_STAT.path(), "anon 1\nfile 2\nkernel 3\nslab_reclaimable 4\n");

        assertThat(GuardFixture.read(host, GuardFixture.terms(RESERVE, Option.some(0L)), GuardFixture.PLENTY).isFailure()).isTrue();
    }
}
