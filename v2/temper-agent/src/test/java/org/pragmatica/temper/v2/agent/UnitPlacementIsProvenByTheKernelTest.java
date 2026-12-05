package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.unit.UnitStarter;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S4-SPLIT Q1: the argv is a request, not proof. A job unit runs only if the `ControlGroup` the kernel reports after the start
/// is the job's cgroup (`BookPaths.jobCgroup`); otherwise it is stopped through the identity-checked stop and the job fails with
/// a typed cause.
class UnitPlacementIsProvenByTheKernelTest {
    private static final List<String> MISPLACED = List.of("/user.slice/user-1001.slice/user@1001.service/app.slice/temper-job-t1.service",
                                                          "/system.slice/temper-job-t1.service",
                                                          "/user.slice/user-1001.slice/user@1001.service/temper-job-t1.service",
                                                          "/temper.slice/temper-job-t2.service",
                                                          "");

    private static UnitStarter starter(StopFixture host) {
        var argv = UnitArgv.unitArgv(UnitFixture.UID, UnitFixture.SCRIPT).unwrap();

        return UnitStarter.unitStarter(host, argv, host.identities, IdentityStop.identityStop(host, host.identities));
    }

    @Test
    void aUnitUnderTheJobCgroupRunsAndIsNotStopped() {
        var host = new StopFixture();

        starter(host).start(UnitFixture.offer("build", 2 * UnitFixture.GIB)).unwrap();

        assertThat(host.stopped()).isFalse();
    }

    @Test
    void aUnitAnywhereElseIsStoppedAndTheJobFailsWithATypedCause() {
        for (var cgroup : MISPLACED) {
            var host = new StopFixture().showing(UnitShowFixture.identified(StopFixture.FRAGMENT, StopFixture.INVOCATION, cgroup));

            var result = starter(host).start(UnitFixture.offer("build", 2 * UnitFixture.GIB));

            assertThat(UnitFixture.causeOf(result)).as(cgroup).isInstanceOf(UnitError.CgroupMisplaced.class);
            assertThat(host.commands).as(cgroup).contains("systemctl --user stop temper-job-t1", "systemctl --user reset-failed temper-job-t1");
        }
    }

    @Test
    void theMisplacedUnitIsStoppedOnlyAfterItsIdentityMatched() {
        var host = new StopFixture().showing(UnitShowFixture.identified(StopFixture.FRAGMENT, StopFixture.INVOCATION, "/system.slice/temper-job-t1.service"));

        starter(host).start(UnitFixture.offer("build", 2 * UnitFixture.GIB));

        var stopAt = host.commands.indexOf("systemctl --user stop temper-job-t1");
        assertThat(host.commands.subList(0, stopAt).stream().filter(command -> command.startsWith("systemctl --user show")).count()).isEqualTo(2);
        assertThat(host.identities.held).containsKey("t1");
    }

    @Test
    void aMisplacedUnitWhoseStopFailsIsAFailureNotASilentRunningUnit() {
        var host = new StopFixture().showing(UnitShowFixture.identified(StopFixture.FRAGMENT, StopFixture.INVOCATION, "/system.slice/temper-job-t1.service"))
                                    .stopExits(1);

        var result = starter(host).start(UnitFixture.offer("build", 2 * UnitFixture.GIB));

        assertThat(result.isFailure()).isTrue();
    }
}
