package org.pragmatica.temper.dist.gate;

import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The check form's condition arms (design 13.4.4, step 6; stages/S0.md GateCheckTest and the caller-scope arm): the row's
/// N(a) over a fixture `/proc` and cgroup tree. Exit 82 prints the residue; 0 means no process or container outside the row's
/// party. Inputs, refusals and the command line are [GateInputsTest] and [GateSurfaceTest].
///
/// Mutations the design requires (each goes red here): `--check` exits 0 always ([#aProcessOutsideTheParty_refusesAndPrintsTheResidue]);
/// the caller's scope excluded ([#aFreshProcessInTheCallersOwnScope_refuses]); a `Transient` test
/// ([#aTransientUserUnit_refuses]); a 60 s threshold ([#noAgeExcludesAProcess]).
class GateCheckTest {
    static final String SESSION = "/user.slice/user-1002.slice/session-5.scope";

    static final String USER_SERVICE = "/user.slice/user-1002.slice/user@1002.service";

    static final String INIT = USER_SERVICE + "/init.scope";
    static final String PERSISTENT = USER_SERVICE + "/app.slice/keeper.service";
    static final String TRANSIENT = USER_SERVICE + "/app.slice/temper-lq-probe.service";
    static final String REACHING = "reboot,login-cap-oom,system-cap-oom,C7";

    @TempDir
    Path dir;

    GateFixture host;

    /// A quiet host: PID 1, and uid 1002's user manager in its `init.scope`. Nothing else runs.
    @BeforeEach
    void quietHost() throws Exception {
        host = new GateFixture(dir).process(1, 0, 0, "/init.scope", "systemd", 5000)
                                   .process(700, 1002, 1, INIT, "systemd", 5000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"reboot", "login-cap-oom", "system-cap-oom", "C7"})
    void noProcessOutsideTheParty_exitsZeroAndExecsNothing(String row) throws Exception {
        var result = host.installed().run("--check", row);

        assertThat(result.rc()).as(result.err()).isZero();
        assertThat(result.out()).isEqualTo("temper-gate: check %s ok\n".formatted(row));
        assertThat(host.systemctlCalls()).as("a check with no standing unit to verify runs no command").isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"reboot," + SESSION, "login-cap-oom," + SESSION, "system-cap-oom,/system.slice/cron.service", "C7," + TRANSIENT})
    void aProcessOutsideTheParty_refusesAndPrintsTheResidue(String row, String cgroup) throws Exception {
        var result = host.process(900, 1003, cgroup, "sleep").installed().run("--check", row);

        assertThat(result.rc()).isEqualTo(82);
        assertThat(result.out()).contains("residue: process pid=900 uid=1003 cgroup=" + cgroup);
        assertThat(result.err()).startsWith("temper-gate: refuse 82 ");
    }

    @ParameterizedTest
    @ValueSource(strings = {"reboot", "login-cap-oom", "C7"})
    void aTransientUserUnit_refuses(String row) throws Exception {
        host.unit(1002, "temper-lq-probe.service", "/run/user/1002/systemd/transient/temper-lq-probe.service")
            .process(901, 1002, 1, TRANSIENT, "sleep", 3);
        var result = host.installed().run("--check", row);

        assertThat(result.rc()).as("systemd-run --user --unit=temper-lq-probe sleep 600").isEqualTo(82);
        assertThat(result.out()).contains("pid=901");
    }

    @ParameterizedTest
    @ValueSource(strings = {"reboot", "login-cap-oom", "C7"})
    void aPersistentUserUnitWithoutKeepKillable_refuses(String row) throws Exception {
        host.unit(1002, "keeper.service", "/home/tfixture/.config/systemd/user/keeper.service")
            .process(902, 1002, 1, PERSISTENT, "keeper", 5000);
        var result = host.installed().run("--check", row);

        assertThat(result.rc()).isEqualTo(82);
        assertThat(result.out()).contains("pid=902");
    }

    @ParameterizedTest
    @ValueSource(strings = {"reboot", "login-cap-oom", "C7"})
    void aPersistentUserUnitRecordedKeepKillable_isStanding(String row) throws Exception {
        keeperStanding("1002 keeper.service /home/tfixture/.config/systemd/user/keeper.service keep-killable");
        var result = host.installed().run("--check", row);

        assertThat(result.rc()).as(result.err() + result.out()).isZero();
        assertThat(host.systemctlCalls()).contains("--machine=1002@ --user show --property=FragmentPath --value keeper.service");
    }

    @Test
    void aKeepKillableUnitWhoseFragmentPathDiffers_isNotTheRecordedUnit() throws Exception {
        keeperStanding("1002 keeper.service /home/tfixture/.config/systemd/user/other.service keep-killable");
        assertThat(host.installed().run("--check", "C7").rc()).isEqualTo(82);
    }

    @Test
    void aUnitRecordedForAnotherUid_isNotStanding() throws Exception {
        keeperStanding("1005 keeper.service /home/tfixture/.config/systemd/user/keeper.service keep-killable");
        assertThat(host.installed().run("--check", "C7").rc()).isEqualTo(82);
    }

    @Test
    void aUnitWithAnyOtherDisposition_isNotStanding() throws Exception {
        keeperStanding("1002 keeper.service /home/tfixture/.config/systemd/user/keeper.service wait");
        assertThat(host.installed().run("--check", "C7").rc()).isEqualTo(82);
    }

    @Test
    void aStandingUnitThatCannotBeVerified_is83_neverStanding() throws Exception {
        keeperStanding("1002 keeper.service /home/tfixture/.config/systemd/user/keeper.service keep-killable");
        host.systemctl("exit 5\n");
        var result = host.installed().run("--check", "C7");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("systemctl show keeper.service exited 5");
    }

    @ParameterizedTest
    @ValueSource(strings = {"reboot", "login-cap-oom"})
    void aFreshProcessInTheCallersOwnScope_refuses(String row) throws Exception {
        host.process(GateFixture.GATE_PID, 1002, 800, SESSION, "python3", 0).process(905, 1002, 1, SESSION, "sleep", 3);
        var result = host.installed().run("--check", row);

        assertThat(result.rc()).as("setsid -f sleep 600 in the caller's scope (R10-13)").isEqualTo(82);
        assertThat(result.out()).contains("pid=905").doesNotContain("pid=%d ".formatted(GateFixture.GATE_PID));
    }

    @ParameterizedTest
    @ValueSource(strings = {"reboot", "login-cap-oom"})
    void theGatesOwnProcessTree_isTheOnlyExclusion(String row) throws Exception {
        host.process(GateFixture.GATE_PID, 1002, 800, SESSION, "python3", 0)
            .process(4001, 1002, GateFixture.GATE_PID, SESSION, "child", 0)
            .process(4002, 1002, 4001, SESSION, "grandchild", 0);
        assertThat(host.installed().run("--check", row).rc()).as("the tree alone").isZero();
        host.process(4003, 1002, 800, SESSION, "sibling", 0);
        var result = host.run("--check", row);

        assertThat(result.rc()).isEqualTo(82);
        assertThat(result.out()).contains("pid=4003").doesNotContain("pid=4000 ", "pid=4001 ", "pid=4002 ");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3, 59, 60, 61, 5000})
    void noAgeExcludesAProcess(int ageSeconds) throws Exception {
        host.process(906, 1003, 1, SESSION, "sleep", ageSeconds).installed();
        assertThat(host.run("--check", "reboot").rc()).as("age %d s", ageSeconds).isEqualTo(82);
    }

    @Test
    void theProcessOfAnyUidInUserSlice_isLoginCapOomsResidue_butNotReboots() throws Exception {
        host.process(907, 0, 1, SESSION, "root-shell", 5000).installed();
        assertThat(host.run("--check", "login-cap-oom").rc()).isEqualTo(82);
        assertThat(host.run("--check", "reboot").rc()).as("uid 0 is not a login uid").isZero();
        assertThat(host.run("--check", "system-cap-oom").rc()).as("not in a system unit").isZero();
    }

    @ParameterizedTest
    @CsvSource({"1000,1000,82", "999,1000,0", "1001,1000,82", "400,400,82", "399,400,0", "1000,2000,0"})
    void aLoginUidIsAtLeastUidMin(int uid, int uidMin, int expected) throws Exception {
        host.write("etc/login.defs",
                   "# comment\nUID_MIN   %d  # login\nUID_MAX 60000\n".formatted(uidMin))
            .process(908, uid, 1, "/system.slice/cron.service", "cron-child", 5000)
            .installed();
        assertThat(host.run("--check", "reboot").rc()).isEqualTo(expected);
    }

    @Test
    void uidMinDefaultsTo1000_whenLoginDefsHasNone() throws Exception {
        host.write("etc/login.defs", "UID_MAX 60000\n")
            .process(909, 1000, 1, "/system.slice/cron.service", "c", 5000)
            .installed();
        assertThat(host.run("--check", "reboot").rc()).isEqualTo(82);
    }

    @Test
    void aUidOwningAUserSlice_isALoginUid_belowUidMin() throws Exception {
        host.process(910, 500, 1, "/user.slice/user-500.slice/session-9.scope", "shell", 5000).installed();
        assertThat(host.run("--check", "reboot").rc()).isEqualTo(82);
    }

    @Test
    void aSystemUnitsLoginUidProcess_isSystemCapOomsResidue_andANonLoginOneIsNot() throws Exception {
        host.process(911, 999, 1, "/system.slice/dbus.service", "dbus", 5000)
            .process(912, 0, 1, "/system.slice/cron.service", "cron", 5000)
            .installed();
        assertThat(host.run("--check", "system-cap-oom").rc()).isZero();
        host.process(913, 1003, 912, "/system.slice/cron.service", "cron-child", 5000);
        var result = host.run("--check", "system-cap-oom");

        assertThat(result.rc()).isEqualTo(82);
        assertThat(result.out()).contains("pid=913").doesNotContain("pid=912 ", "pid=911 ");
    }

    @Test
    void c7_isUserManagerUnitsOnly_notSessionsAndNotInitScope() throws Exception {
        host.process(914, 1002, 1, SESSION, "shell", 5000).installed();
        assertThat(host.run("--check", "C7").rc()).as("a session scope is not in a user@ service").isZero();
        host.process(915, 1002, 1, USER_SERVICE, "loose", 5000);
        var result = host.run("--check", "C7");

        assertThat(result.rc()).as("a process in the service's own cgroup, outside init.scope").isEqualTo(82);
        assertThat(result.out()).contains("pid=915").doesNotContain("pid=700 ");
    }

    @Test
    void theUserManagersInitScope_isStanding_underEveryReachingRow() throws Exception {
        for (var row : REACHING.split(",")) {
            assertThat(host.installed().run("--check", row).rc()).as(row).isZero();
        }
    }

    @ParameterizedTest
    @CsvSource({"reboot,82", "system-cap-oom,82", "login-cap-oom,0", "C7,0"})
    void aRunningSystemDaemonContainer_isNotStandingUnlessRecorded(String row, int expected) throws Exception {
        host.process(920, 0, 1, scope(GateFixture.CID), "app", 5000).installed();
        var result = host.run("--check", row);

        assertThat(result.rc()).isEqualTo(expected);
        if (expected == 82) assertThat(result.out()).contains("container id=" + GateFixture.CID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"reboot", "system-cap-oom"})
    void aContainerRecordedInStanding_isStanding_andAnEmptyScopeIsNotRunning(String row) throws Exception {
        host.process(921,
                     0,
                     1,
                     scope(GateFixture.CID),
                     "pg",
                     5000)
            .cgroup(scope(GateFixture.CID2))
            .standing("container %s temper-pg\n".formatted(GateFixture.CID))
            .installed();
        assertThat(host.run("--check", row).rc()).isZero();
    }

    @Test
    void aContainerWhoseProcessIsInAChildCgroup_isRunning() throws Exception {
        host.process(922, 0, 1, scope(GateFixture.CID) + "/payload", "app", 5000).installed();
        assertThat(host.run("--check", "reboot").rc()).isEqualTo(82);
    }

    @Test
    void aV2Cgroup_isInRebootsResidue_andNowhereElse() throws Exception {
        host.process(923, 0, 1, "/temper.slice/job-7.scope", "worker", 5000).installed();
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(82);
        assertThat(result.out()).contains("v2 cgroup /temper.slice/job-7.scope");
        assertThat(host.run("--check", "login-cap-oom").rc()).isZero();
        assertThat(host.run("--check", "system-cap-oom").rc()).isZero();
    }

    @Test
    void workerTerm_isTheDockerScopesOutsideTemperSliceNotInStanding() throws Exception {
        host.process(930, 0, 1, scope(GateFixture.CID), "app", 5000).installed();
        var outside = host.run("--check", "v1-controller-restart", "--worker-term");

        assertThat(outside.rc()).isEqualTo(82);
        assertThat(outside.out()).contains("container id=" + GateFixture.CID);
        host.process(931, 0, 1, USER_SERVICE + "/docker-%s.scope".formatted(GateFixture.CID2), "app", 5000);
        assertThat(host.run("--check", "v1-controller-restart", "--worker-term").out()).contains(GateFixture.CID2);
    }

    @Test
    void workerTerm_ignoresTemperSliceAndStandingAndEmptyScopes() throws Exception {
        host.process(932,
                     0,
                     1,
                     "/temper.slice" + scope(GateFixture.CID),
                     "job",
                     5000)
            .process(933,
                     0,
                     1,
                     scope(GateFixture.CID2),
                     "pg",
                     5000)
            .cgroup("/system.slice/docker-" + "c".repeat(64) + ".scope")
            .standing("container %s temper-pg\n".formatted(GateFixture.CID2))
            .installed();
        assertThat(host.run("--check", "v1-controller-restart", "--worker-term").rc()).isZero();
    }

    @Test
    void workerTerm_isNotTheWholeCondition() throws Exception {
        host.installed();
        assertThat(host.run("--check", "v1-controller-restart").rc()).as("the Mac driver's, not a host's").isEqualTo(83);
        assertThat(host.run("--check", "reboot", "--worker-term").rc()).as("reboot has no per-worker term")
                  .isEqualTo(83);
    }

    private void keeperStanding(String unitRecord) throws Exception {
        host.unit(1002, "keeper.service", "/home/tfixture/.config/systemd/user/keeper.service")
            .process(903, 1002, 1, PERSISTENT, "keeper", 5000)
            .standing("unit " + unitRecord + "\n")
            .installed();
    }

    private static String scope(String id) {
        return "/system.slice/docker-%s.scope".formatted(id);
    }
}
