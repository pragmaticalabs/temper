package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.drift.DriftAlarm;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// IP's reads of the docker group (D689-692), unit twin of `LiveGroupsDriftTest` (S2.md 107-108): drift when a live set holds
/// the gid of `/run/docker.sock` (the manager's, or the agent's own), or the group database lists `temper` or makes it the
/// primary gid. Each arm alone; the clean host is the control.
class LiveGroupsDriftUnitTest {
    private static final String WITH_DOCKER = DriftFixture.statusOf("1001 " + DriftFixture.DOCKER_GID);

    private static void assertDrift(DriftReading reading, String mentions) {
        assertThat(reading.headroomZero()).isTrue();
        assertThat(reading.alarms()).contains(DriftAlarm.PARTITION_DRIFT);
        assertThat(reading.differences()).anyMatch(text -> text.contains(mentions));
    }

    @Test
    void theManagersLiveSetHoldingTheGidIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_STATUS.of(DriftFixture.MANAGER_PID), WITH_DOCKER);
        assertDrift(fixture.readOk(), "manager");
    }

    @Test
    void theAgentsOwnLiveSetHoldingTheGidIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), WITH_DOCKER);
        assertDrift(fixture.readOk(), "agent");
    }

    @Test
    void theDatabaseListingTemperInTheGroupIsDriftWithNoLiveSetHoldingIt(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.GROUP_ROW, 0, "docker:x:998:aether,temper\n");
        assertDrift(fixture.readOk(), "group database");
    }

    @Test
    void temperAsASoleMemberIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.GROUP_ROW, 0, "docker:x:998:temper\n");
        assertDrift(fixture.readOk(), "group database");
    }

    @Test
    void aMemberWhoseNameOnlyContainsTemperIsNotTemper(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.GROUP_ROW, 0, "docker:x:998:temperature,aether\n");
        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void theGidAsTempersPrimaryGidIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.PASSWD_ROW, 0, "temper:x:1001:998::/home/temper:/bin/bash\n");
        assertDrift(fixture.readOk(), "primary");
    }

    @Test
    void aGroupWithNoDatabaseRowIsNoDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.GROUP_ROW, 2, "");
        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void theGidTheAgentComparesIsTheSocketsNotAConstant(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.SOCKET_GID, 0, "1500\n")
                        .on("getent group 1500", 0, "docker:x:1500:temper\n");
        assertDrift(fixture.readOk(), "group database");
    }
}
