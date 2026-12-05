package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.agent.drift.DriftAlarm;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// S6 ("jobs never reach the system docker"), delta-134-narrowed C-134N(4) and C-134N-F4F6 pick (2): the agent reads, at every
/// poll, the group set of uid `temper`, and it must be exactly {`temper`}. Any second group is `partition-drift` with `H=0`, and
/// the difference names the extra groups. The set is read where the host keeps it (the group database, `id -Gn temper`) and
/// where it is live (the `Groups:` line of the agent's and of the user manager's `/proc/<pid>/status`, against `temper`'s primary
/// gid). A set that cannot be read fails the read (the poll loop turns that into `H=0`): it is never green. Root's drift-read
/// reads the same set independently (`d1_aGroupInTheDatabase_isRed`), so this class pins the agent's reader alone.
class GroupSetIsTemperOnlyTest {
    private static final String ID_GROUPS = DriftFixture.ID_GROUPS;
    private static final int OTHER_GID = 5000;
    private static final int DOCKER_GID = 999;
    private static final String FOUR_1500 = "1500\t1500\t1500\t1500";

    private static void assertRed(DriftReading reading, String naming) {
        assertThat(reading.headroomZero()).isTrue();
        assertThat(reading.alarms()).contains(DriftAlarm.PARTITION_DRIFT);
        assertThat(reading.differences()).anyMatch(text -> text.contains(naming));
    }

    @Test
    void exactlyTemperIsGreen(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(ID_GROUPS, 0, "temper\n");
        var reading = fixture.readOk();

        assertThat(reading.differences()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"docker", "temper-job", "systemd-journal"})
    void temperAlsoInOneMoreGroupIsRedAndNamesIt(String extra, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(ID_GROUPS, 0, "temper " + extra + "\n");
        assertRed(fixture.readOk(), extra);
    }

    @Test
    void everyExtraGroupIsNamed(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(ID_GROUPS, 0, "temper docker systemd-journal\n");
        var reading = fixture.readOk();

        assertRed(reading, "docker");
        assertThat(String.join(" ", reading.differences())).contains("systemd-journal");
    }

    @Test
    void theExtraGroupMayComeBeforeTemper(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(ID_GROUPS, 0, "docker temper\n");
        assertRed(fixture.readOk(), "docker");
    }

    @Test
    void aSetWithoutTemperIsRed(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(ID_GROUPS, 0, "docker\n");
        assertRed(fixture.readOk(), "docker");
    }

    @Test
    void aGroupWhoseNameOnlyContainsTemperIsAnotherGroup(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(ID_GROUPS, 0, "temper temperature\n");
        assertRed(fixture.readOk(), "temperature");
    }

    @Test
    void theAgentsLiveGroupsHoldingAnotherGidIsRed(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), DriftFixture.statusOf("1001 " + OTHER_GID));
        assertRed(fixture.readOk(), "agent");
    }

    @Test
    void theManagersLiveGroupsHoldingAnotherGidIsRed(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_STATUS.of(DriftFixture.MANAGER_PID), DriftFixture.statusOf("1001 " + OTHER_GID));
        assertRed(fixture.readOk(), "manager");
    }

    @Test
    void liveGroupsOfOnlyTempersPrimaryGidOrNoneAreGreen(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), DriftFixture.statusOf(""));
        fixture.host.file(HostPath.PROC_STATUS.of(DriftFixture.MANAGER_PID), DriftFixture.statusOf("1001"));
        assertThat(fixture.readOk().differences()).isEmpty();
    }

    @Test
    void theLiveGroupsAreHeldAgainstThePrimaryGidOfThePasswdRowNotAConstant(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.PASSWD_ROW, 0, "temper:x:1001:1500::/home/temper:/bin/bash\n");
        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), DriftFixture.statusOf(FOUR_1500, "1500"));
        fixture.host.file(HostPath.PROC_STATUS.of(DriftFixture.MANAGER_PID), DriftFixture.statusOf(FOUR_1500, "1500"));
        assertThat(fixture.readOk().differences()).isEmpty();
        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), DriftFixture.statusOf("1500"));
        assertRed(fixture.readOk(), "agent");
    }

    @Test
    void aGroupSetThatCannotBeStartedIsUnreadNeverGreen(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.unstartable(ID_GROUPS);
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 127})
    void aGroupSetThatExitsNonZeroIsUnreadNeverGreen(int exit, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(ID_GROUPS, exit, "temper\n");
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "temper", "temper\ndocker\n", "temper  docker\n", " temper\n"})
    void aGroupSetThatIsNotOneLineOfNamesIsUnreadNeverGreen(String output, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(ID_GROUPS, 0, output);
        assertThat(fixture.read().isFailure()).isTrue();
    }

    /// G4 reversed (CTO): `Groups:` lists only the supplementary groups, so the primary gid is read from `Gid:`, all four of its
    /// fields (real, effective, saved, filesystem), each of which must be temper's gid.
    private static String gidsWith(int index, int gid) {
        var fields = new String[]{"1001", "1001", "1001", "1001"};
        fields[index] = String.valueOf(gid);
        return String.join("\t", fields);
    }

    @Test
    void anAgentWhosePrimaryGidIsDockerIsRedAndNamesIt(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);
        var docker = DOCKER_GID + "\t" + DOCKER_GID + "\t" + DOCKER_GID + "\t" + DOCKER_GID;

        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), DriftFixture.statusOf(docker, "1001"));
        assertRed(fixture.readOk(), "agent");
        assertThat(String.join(" ", fixture.readOk().differences())).contains(String.valueOf(DOCKER_GID));
    }

    @Test
    void aManagerWhosePrimaryGidIsDockerIsRedAndNamesIt(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);
        var docker = DOCKER_GID + "\t" + DOCKER_GID + "\t" + DOCKER_GID + "\t" + DOCKER_GID;

        fixture.host.file(HostPath.PROC_STATUS.of(DriftFixture.MANAGER_PID), DriftFixture.statusOf(docker, "1001"));
        assertRed(fixture.readOk(), "manager");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void oneGidFieldOfTheAgentDifferingIsRed(int index, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), DriftFixture.statusOf(gidsWith(index, DOCKER_GID), "1001"));
        assertRed(fixture.readOk(), "agent");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void oneGidFieldOfTheManagerDifferingIsRed(int index, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_STATUS.of(DriftFixture.MANAGER_PID),
                          DriftFixture.statusOf(gidsWith(index, DOCKER_GID), "1001"));
        assertRed(fixture.readOk(), "manager");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1001", "1001\t1001\t1001", "1001\t1001\t1001\t1001\t1001", "1001\t1001\tdocker\t1001"})
    void aGidLineThatIsNotFourIdsIsUnreadNeverGreen(String gids, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), DriftFixture.statusOf(gids, "1001"));
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aStatusWithoutAGidLineIsUnreadNeverGreen(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_STATUS.of(DriftFixture.MANAGER_PID),
                          "Name:\tjava\nUid:\t1001\t1001\t1001\t1001\nGroups:\t1001 \n");
        assertThat(fixture.read().isFailure()).isTrue();
    }
}
