package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// A drift input that cannot be read fails the whole read (the poll loop turns that into `H=0`); it never reads as quiet.
class DriftReadFailureUnitTest {
    @Test
    void aMissingSliceCapFailsTheRead(@TempDir Path dir) throws Exception {
        var fixture = DriftFixture.clean(dir);

        Files.delete(dir.resolve("." + HostPath.CGROUP_MEMORY_MAX.in("system.slice")).normalize());
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aMaxThatIsNotANumberFailsTheRead(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.CGROUP_MEMORY_MAX.in("temper.slice"), "max\n");
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aMissingVmFileFailsTheRead(@TempDir Path dir) throws Exception {
        var fixture = DriftFixture.clean(dir);

        Files.delete(dir.resolve("." + HostPath.VM_MIN_FREE_KBYTES.path()).normalize());
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aManagerThatIsNotRunningFailsTheRead(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.MAIN_PID, 0, "0\n");
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aDockerSocketThatIsNotThereFailsTheRead(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.SOCKET_GID, 1, "stat: cannot statx '/run/docker.sock': No such file or directory\n");
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aCrontabThatCannotBeStartedFailsTheRead(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.unstartable(DriftFixture.CRONTAB);
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aDockerInfoThatCannotBeStartedFailsTheRead(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.unstartable(DriftFixture.DOCKER_INFO);
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aDockerInfoThatFailsToAnswerFailsTheRead(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.DOCKER_INFO, 1, "Cannot connect to the Docker daemon\n");
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aStatusWithoutAGroupsLineFailsTheRead(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), "Name:\tjava\nUid:\t1001\t1001\t1001\t1001\n");
        assertThat(fixture.read().isFailure()).isTrue();
    }
}
