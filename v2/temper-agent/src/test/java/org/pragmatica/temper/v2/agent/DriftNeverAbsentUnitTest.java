package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// `HostError.Absent` is the answer of a read whose file may be missing (no ZFS, so no ARC files); every input of the drift read is
/// required, so a drift read never ends `Absent`: a consumer that reads `Absent` as "not there, carry on" would skip the guard.
/// A manager that exited during the read is told apart from a file that is simply not there.
class DriftNeverAbsentUnitTest {
    static Stream<String> requiredFiles() {
        return Stream.of(HostPath.CGROUP_MEMORY_MAX.in("temper.slice").unwrap(),
                         HostPath.CGROUP_MEMORY_MAX.in("user.slice").unwrap(),
                         HostPath.CGROUP_MEMORY_MAX.in("system.slice").unwrap(),
                         HostPath.VM_MIN_FREE_KBYTES.path(),
                         HostPath.VM_WATERMARK_SCALE_FACTOR.path(),
                         HostPath.PROC_SELF_STATUS.path());
    }

    @ParameterizedTest
    @MethodSource("requiredFiles")
    void aRequiredFileThatIsNotThereFailsTheReadButNotAsAbsent(String file, @TempDir Path dir) {
        var read = DriftFixture.clean(dir).remove(file).read();

        assertThat(read.isFailure()).isTrue();
        assertThat(ReadKind.endsAbsent(read)).isFalse();
    }

    @Test
    void aManagerThatExitedBeforeItsStatusIsReadIsReportedAsExited(@TempDir Path dir) {
        var read = DriftFixture.clean(dir).remove(HostPath.PROC_STATUS.of(DriftFixture.MANAGER_PID)).read();

        assertThat(read.isFailure()).isTrue();
        assertThat(ReadKind.endsAbsent(read)).isFalse();
        assertThat(ReadKind.message(read)).contains("exited").contains(String.valueOf(DriftFixture.MANAGER_PID));
    }

    @Test
    void aManagerThatExitedBeforeItsCgroupIsReadIsReportedAsExited(@TempDir Path dir) {
        var read = DriftFixture.clean(dir).remove(HostPath.PROC_CGROUP.of(DriftFixture.MANAGER_PID)).read();

        assertThat(read.isFailure()).isTrue();
        assertThat(ReadKind.endsAbsent(read)).isFalse();
        assertThat(ReadKind.message(read)).contains("exited").contains(String.valueOf(DriftFixture.MANAGER_PID));
    }
}
