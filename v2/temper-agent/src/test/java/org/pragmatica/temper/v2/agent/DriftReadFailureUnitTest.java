package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// A drift input that cannot be read fails the whole read (the poll loop turns that into `H=0`); it never reads as quiet.
class DriftReadFailureUnitTest {
    @Test
    void aMissingSliceCapFailsTheRead(@TempDir Path dir) throws Exception {
        var fixture = DriftFixture.clean(dir);

        Files.delete(dir.resolve("." + HostPath.CGROUP_MEMORY_MAX.in("system.slice").unwrap()).normalize());
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aMaxThatIsNotANumberFailsTheRead(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.CGROUP_MEMORY_MAX.in("temper.slice").unwrap(), "max\n");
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

    /// Whether `temper` may use cron or at is not the agent's question: a host where both work reads as clean, and neither is run.
    @Test
    void theReadNeverAsksForCronOrAt(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file("/usr/bin/atq", "#!/bin/sh\n");
        fixture.commands.on("crontab -l", 0, "").on("/usr/bin/atq", 0, "");
        assertThat(fixture.readOk().differences()).isEmpty();
        assertThat(fixture.commands.calls()).noneMatch(call -> call.contains("crontab") || call.contains("atq"));
    }

    @ParameterizedTest
    @ValueSource(strings = {DriftFixture.DOCKER_SECURITY, DriftFixture.DOCKER_ROOT})
    void aDockerInfoThatCannotBeStartedFailsTheRead(String call, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.unstartable(call);
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {DriftFixture.DOCKER_SECURITY, DriftFixture.DOCKER_ROOT})
    void aDockerInfoThatFailsToAnswerFailsTheRead(String call, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(call, 1, "Cannot connect to the Docker daemon\n");
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aStatusWithoutAGroupsLineFailsTheRead(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), "Name:\tjava\nUid:\t1001\t1001\t1001\t1001\n");
        assertThat(fixture.read().isFailure()).isTrue();
    }
}
