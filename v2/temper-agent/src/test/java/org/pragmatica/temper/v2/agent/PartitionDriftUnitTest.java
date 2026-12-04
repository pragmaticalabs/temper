package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.drift.DriftAlarm;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// AD0's drift guard (D675-679), unit twin of the host row `PartitionDriftRefusesTest` (S2.md 100), over fake files (CTO
/// ruling G8: additive; the host row stays). Positive control first: the clean fake host reads no drift, so every red below
/// is the one change the test made.
class PartitionDriftUnitTest {
    private static void assertDrift(DriftReading reading) {
        assertThat(reading.headroomZero()).isTrue();
        assertThat(reading.alarms()).contains(DriftAlarm.PARTITION_DRIFT);
    }

    @Test
    void aCleanHostReadsNoDrift(@TempDir Path dir) {
        var reading = DriftFixture.clean(dir).readOk();

        assertThat(reading.differences()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
        assertThat(reading.alarms()).isEmpty();
    }

    @Test
    void theQueueSliceCapChangedByHandIsDrift(@TempDir Path dir) {
        var reading = DriftFixture.clean(dir).memoryMax("temper.slice", DriftFixture.Q + 1).readOk();

        assertDrift(reading);
        assertThat(reading.differences()).anyMatch(text -> text.contains("temper.slice"));
    }

    @Test
    void theLoginSliceCapChangedByHandIsDrift(@TempDir Path dir) {
        var reading = DriftFixture.clean(dir).memoryMax("user.slice", DriftFixture.L - 1).readOk();

        assertDrift(reading);
        assertThat(reading.differences()).anyMatch(text -> text.contains("user.slice"));
    }

    @Test
    void theStandingSliceCapChangedByHandIsDrift(@TempDir Path dir) {
        var reading = DriftFixture.clean(dir).memoryMax("system.slice", DriftFixture.S + 1).readOk();

        assertDrift(reading);
        assertThat(reading.differences()).anyMatch(text -> text.contains("system.slice"));
    }

    @Test
    void theDockerUnitsOomFloorChangedIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.DOCKER_ADJ, 0, "-900\n");
        assertDrift(fixture.readOk());
    }

    @Test
    void theManagerOutsideTheQueueSliceIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_CGROUP.of(DriftFixture.MANAGER_PID), "0::/user.slice/user-1001.slice/user@1001.service\n");
        assertDrift(fixture.readOk());
    }

    @Test
    void minFreeKbytesChangedIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.VM_MIN_FREE_KBYTES.path(), "67585\n");
        assertDrift(fixture.readOk());
    }

    @Test
    void watermarkScaleFactorChangedIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.VM_WATERMARK_SCALE_FACTOR.path(), "11\n");
        assertDrift(fixture.readOk());
    }

    @Test
    void aFourthRootChildWithAProcessIsDrift(@TempDir Path dir) {
        var reading = DriftFixture.clean(dir).cgroup("rogue.slice", true, 1024).readOk();

        assertDrift(reading);
        assertThat(reading.differences()).anyMatch(text -> text.contains("rogue.slice"));
    }

    @Test
    void aFourthRootChildWithOnlyADeepProcessIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir).cgroup("rogue.slice", true, 1024);

        fixture.cgroup("rogue.slice/inner.service", true, 1024);
        assertDrift(fixture.readOk());
    }

    @Test
    void aFourthRootChildWithoutAProcessAboveSixtyFourMibIsDrift(@TempDir Path dir) {
        assertDrift(DriftFixture.clean(dir).cgroup("rogue.mount", false, 64 * DriftFixture.MIB + 1).readOk());
    }

    @Test
    void aFourthRootChildAtExactlySixtyFourMibWithoutAProcessIsQuiet(@TempDir Path dir) {
        var reading = DriftFixture.clean(dir).cgroup("cache.mount", false, 64 * DriftFixture.MIB).readOk();

        assertThat(reading.headroomZero()).isFalse();
    }

    @Test
    void theEmptyMountUnitsAreNotChildrenForThisCheck(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.cgroup("proc-sys-fs-binfmt_misc.mount", false, 0)
               .cgroup("run-user-1001.mount", false, 8192);
        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void aTransientStandingUnitWithOomGroupOneIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.cgroup("system.slice/transient.service", true, 1024).oomGroup("system.slice/transient.service", 1);
        assertDrift(fixture.readOk());
    }

    @Test
    void anOomGroupOneUnderTheQueueSliceIsDrift(@TempDir Path dir) {
        assertDrift(DriftFixture.clean(dir).oomGroup("temper.slice/temper-iso-7.slice", 1).readOk());
    }

    @Test
    void anOomGroupOneDeepInASubtreeIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.cgroup("user.slice/user-1001.slice/session-3.scope", true, 1024)
               .cgroup("user.slice/user-1001.slice/session-3.scope/inner", true, 1024)
               .oomGroup("user.slice/user-1001.slice/session-3.scope/inner", 1);
        assertDrift(fixture.readOk());
    }

    @Test
    void anOomGroupOneOnARootChildItselfIsDrift(@TempDir Path dir) {
        assertDrift(DriftFixture.clean(dir).oomGroup("init.scope", 1).readOk());
    }

    @Test
    void aCgroupWithoutAnOomGroupFileHoldsNoGroupKill(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.CGROUP_EVENTS.in("system.slice/nomem.service").unwrap(), "populated 1\n");
        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void anOomGroupOneInsideAnEmptyMountUnitIsNotWalked(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.oomGroup("dev-hugepages.mount", 1);
        assertThat(fixture.readOk().headroomZero()).isFalse();
    }
}
