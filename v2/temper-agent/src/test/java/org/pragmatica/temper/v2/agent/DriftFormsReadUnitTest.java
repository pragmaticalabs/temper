package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S2-PARSE-4 and C-S2-PARSE-5 through the drift guard that consumes them: the user manager's `/proc/<pid>/cgroup` (text form) and the
/// `getent` rows of the docker group and of `temper` (record form). A text or row that does not fit its form fails the whole drift read;
/// it never reads as a row the guard picked, as an empty member list, or as quiet. `getent`'s exit 2 is absence, and only that.
class DriftFormsReadUnitTest {
    static Stream<String> managerCgroups() {
        return Stream.of("12:memory:/x\n0::/temper.slice/user@1001.service\n",
                         "0::/temper.slice/user@1001.service\n1:name=systemd:/x\n",
                         "1:name=systemd:/temper.slice/user@1001.service\n",
                         "/temper.slice/user@1001.service\n",
                         "0::\n",
                         "0::temper.slice/user@1001.service\n",
                         "",
                         "0::/temper.slice/user@1001.service");
    }

    static Stream<String> groupRows() {
        return Stream.of("docker:x:998\n",
                         "docker:x:998:aether:extra\n",
                         "docker:x:docker:aether\n",
                         "docker:x:998:aether\ndocker:x:998:aether\n",
                         "docker:x:998:aether,,temper\n",
                         "",
                         "docker:x:998:aether");
    }

    static Stream<String> passwdRows() {
        return Stream.of("temper:x:1001:1001::/home/temper\n",
                         "temper:x:1001:1001::/home/temper:/bin/bash:extra\n",
                         "temper:x:1001:temper::/home/temper:/bin/bash\n",
                         "temper:x:uid:1001::/home/temper:/bin/bash\n",
                         "temper:x:1001:1001::/home/temper:/bin/bash\ntemper:x:1001:1001::/home/temper:/bin/bash\n",
                         "");
    }

    @ParameterizedTest
    @MethodSource("managerCgroups")
    void aManagerCgroupTextThatIsNotOneUnifiedAbsoluteLineFailsTheRead(String text, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_CGROUP.of(DriftFixture.MANAGER_PID), text);
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void aManagerInAnotherSliceIsDriftNotAFailure(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_CGROUP.of(DriftFixture.MANAGER_PID), "0::/user.slice/user-1001.slice/user@1001.service\n");
        assertThat(fixture.readOk().headroomZero()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("groupRows")
    void aGroupRowThatIsNotOneRecordOfFourFieldsFailsTheRead(String row, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.GROUP_ROW, 0, row);
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("passwdRows")
    void aPasswdRowThatIsNotOneRecordOfSevenFieldsFailsTheRead(String row, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.PASSWD_ROW, 0, row);
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 127, 137, 255})
    void anyExitOfGetentGroupOtherThanZeroAndTwoIsUnreadable(int exit, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.GROUP_ROW, exit, "docker:x:998:temper\n");
        assertThat(ReadKind.of(fixture.read())).isEqualTo("unreadable");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 127, 137, 255})
    void anyExitOfGetentPasswdOtherThanZeroIsFailed(int exit, @TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.PASSWD_ROW, exit, "temper:x:1001:1001::/home/temper:/bin/bash\n");
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void getentGroupExitTwoIsAbsentAndStaysQuietEvenWhenItsOutputNamesTemper(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.GROUP_ROW, 2, "docker:x:998:temper\n");
        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void theUnstartableGetentGroupIsUnreadableNotAnAbsentRow(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.unstartable(DriftFixture.GROUP_ROW);
        assertThat(ReadKind.of(fixture.read())).isEqualTo("unreadable");
    }

    @Test
    void aUserWithNoPasswdRowFailsTheReadAsAbsent(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.PASSWD_ROW, 2, "");
        assertThat(ReadKind.of(fixture.read())).isEqualTo("absent");
    }
}
