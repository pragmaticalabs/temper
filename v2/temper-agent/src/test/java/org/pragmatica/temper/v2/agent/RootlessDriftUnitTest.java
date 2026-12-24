package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// IP's rootless read (D699-701): `docker info` on the user's socket lists `name=rootless` in `SecurityOptions` and
/// `/var/lib/temper-docker` as its root; a rootful daemon installed by hand in its place is drift.
class RootlessDriftUnitTest {
    @Test
    void aRootlessDaemonOnTheTemperRootIsQuiet(@TempDir Path dir) {
        assertThat(DriftFixture.clean(dir).readOk().headroomZero()).isFalse();
    }

    @Test
    void aDaemonWithoutTheRootlessOptionIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.DOCKER_SECURITY, 0, "[\"name=seccomp,profile=builtin\"]\n");
        assertThat(fixture.readOk().differences()).containsExactly("temper-docker SecurityOptions is [\"name=seccomp,profile=builtin\"], the terms say it has \"name=rootless\"");
    }

    @Test
    void aRootlessDaemonOnAnotherRootIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.DOCKER_ROOT, 0, "/var/lib/docker\n");
        assertThat(fixture.readOk().differences()).containsExactly("temper-docker DockerRootDir is /var/lib/docker, the terms say /var/lib/temper-docker");
    }

    @Test
    void aRootDirOnlySharingThePrefixIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.DOCKER_ROOT, 0, "/var/lib/temper-docker-old\n");
        assertThat(fixture.readOk().headroomZero()).isTrue();
    }
}
