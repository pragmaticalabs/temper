package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// The seams' production adapters: files under a root, statfs, and a process.
class HostAdaptersTest {
    @Test
    void aFileUnderTheRootIsRead(@TempDir Path root) {
        var host = FakeHost.under(root).file(HostPath.MEMINFO.path(), "MemTotal: 1 kB\n");

        assertThat(host.files().read(HostPath.MEMINFO.path()).unwrap()).isEqualTo("MemTotal: 1 kB\n");
    }

    @Test
    void aFileThatIsNotThereIsNoneForFindAndAFailureForRead(@TempDir Path root) {
        var files = FakeHost.under(root).files();

        assertThat(files.find(HostPath.MEMINFO.path()).unwrap().isEmpty()).isTrue();
        assertThat(files.read(HostPath.MEMINFO.path()).isFailure()).isTrue();
    }

    @Test
    void aPathLeavingTheRootIsRefused(@TempDir Path root) {
        assertThat(FakeHost.under(root).files().find("/../outside").isFailure()).isTrue();
    }

    @Test
    void aDirectoryIsNotReadAsAFile(@TempDir Path root) {
        var host = FakeHost.under(root).file(HostPath.CGROUP_MEMORY_STAT.in("dir/memory.stat"), "1");

        assertThat(host.files().find(HostPath.CGROUP_MEMORY_STAT.in("dir")).isFailure()).isTrue();
    }

    @Test
    void fileStoreDiskReportsPositiveUsableSpace(@TempDir Path root) {
        assertThat(HostAdapters.fileStoreDisk().freeBytes(root.toString()).unwrap()).isPositive();
    }

    @Test
    void fileStoreDiskRefusesAPathThatIsNotThere(@TempDir Path root) {
        assertThat(HostAdapters.fileStoreDisk().freeBytes(root.resolve("nope").toString()).isFailure()).isTrue();
    }

    @Test
    void aCommandThatExitsNonZeroIsASuccessCarryingItsExitAndBothStreams() {
        var output = HostAdapters.processRunner().run(List.of("sh", "-c", "echo out; echo err 1>&2; exit 3")).unwrap();

        assertThat(output.exit()).isEqualTo(3);
        assertThat(output.output()).contains("out").contains("err");
    }

    @Test
    void aCommandThatCannotBeStartedIsAFailure() {
        assertThat(HostAdapters.processRunner().run(List.of("/nonexistent/temper-no-such-command")).isFailure()).isTrue();
    }
}
