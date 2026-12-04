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
/// changed and no alarm is raised. The host test of the same row is LowDiskRefusesTest (S2.md 101, host-only; CTO ruling G8); this is its unit twin.
class DiskGuardUnitTest {
    private static final long RESERVE = 1_000_000_000L;

    private static GuardReading withFree(Path root, long free) {
        return GuardFixture.read(GuardFixture.host(root, 20_000, 3000),
                                 GuardFixture.terms(RESERVE, Option.some(0L)),
                                 _ -> Result.success(free)).unwrap();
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
    void theWorkspacePathIsTheOneMeasured(@TempDir Path root) {
        var asked = new ArrayList<String>();

        GuardFixture.read(GuardFixture.host(root, 20_000, 3000),
                          GuardFixture.terms(RESERVE, Option.some(0L)),
                          path -> {
                              asked.add(path);
                              return Result.success(50_000L);
                          });

        assertThat(asked).isEqualTo(List.of(GuardFixture.WORKSPACE));
    }

    @Test
    void aProbeThatFailsRefusesTheRead(@TempDir Path root) {
        var read = GuardFixture.read(GuardFixture.host(root, 20_000, 3000),
                                     GuardFixture.terms(RESERVE, Option.some(0L)),
                                     path -> HostError.Unreadable.unreadable(path, "statfs failed").result());

        assertThat(read.isFailure()).isTrue();
    }
}
