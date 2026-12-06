package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.guard.GuardReading;
import org.pragmatica.temper.v2.agent.seam.HostError;

import static org.assertj.core.api.Assertions.assertThat;

/// AD9 (D936): the agent refuses offers while disk_free < disk_floor. A refusal guard, not an admission model: H is not
/// changed and no alarm is raised. The roots it measures, and the fail-closed read, are C-AD9-FS (`HostBookRefusesOnEveryWriteRootTest`).
class DiskGuardUnitTest {
    private static final long RESERVE = 1_000_000_000L;

    private static GuardReading withFree(Path root, long free) {
        return GuardFixture.read(GuardFixture.host(root, 20_000, 3000),
                                 GuardFixture.terms(RESERVE, Option.some(0L)),
                                 FakeDisk.uniform(free)).unwrap();
    }

    @Test
    void belowTheFloorRefusesOffersButLeavesHAndAlarmsAlone(@TempDir Path root) {
        var reading = withFree(root, GuardFixture.DISK_FLOOR - 1);

        assertThat(reading.refusesOffers()).isTrue();
        assertThat(reading.diskFree()).isEqualTo(GuardFixture.DISK_FLOOR - 1);
        assertThat(reading.headroomZero()).isFalse();
        assertThat(reading.alarms()).isEmpty();
    }

    @Test
    void atTheFloorOffersAreNotRefused(@TempDir Path root) {
        assertThat(withFree(root, GuardFixture.DISK_FLOOR).refusesOffers()).isFalse();
    }

    @Test
    void aboveTheFloorOffersAreNotRefused(@TempDir Path root) {
        var reading = withFree(root, GuardFixture.DISK_FLOOR + 1);

        assertThat(reading.refusesOffers()).isFalse();
        assertThat(reading.diskFree()).isEqualTo(GuardFixture.DISK_FLOOR + 1);
    }

    @Test
    void theWorkspacePathIsTheOneMeasuredWhenEveryRootIsOnItsFilesystem(@TempDir Path root) {
        var disk = FakeDisk.uniform(50_000L);

        GuardFixture.read(GuardFixture.host(root, 20_000, 3000), GuardFixture.terms(RESERVE, Option.some(0L)), disk);

        assertThat(disk.freeReads).isEqualTo(List.of(GuardFixture.WORKSPACE));
    }

    @Test
    void aProbeThatFailsReadsAsNoFreeBytes_soTheOfferIsRefused(@TempDir Path root) {
        var read = GuardFixture.read(GuardFixture.host(root, 20_000, 3000),
                                     GuardFixture.terms(RESERVE, Option.some(0L)),
                                     FakeDisk.uniform(50_000L).freeFails(GuardFixture.WORKSPACE));

        assertThat(read.isSuccess()).isTrue();
        assertThat(read.unwrap().refusesOffers()).isTrue();
        assertThat(read.unwrap().diskFree()).isZero();
    }
}
