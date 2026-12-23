package org.pragmatica.temper.v2.agent;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.unit.UnitManager;
import org.pragmatica.temper.v2.agent.unit.UnitStarter;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The job unit's manager is a parameter of the start, of the identity-checked stop and of the `ControlGroup` read-back: against a
/// host whose manager is another uid's, every command (`systemd-run`, `show`, `stop`, `reset-failed`) addresses THAT manager and
/// none the agent's own (uid 1001 in the other fixtures).
class JobManagerIsAParameterTest {
    private static final String OTHER = "2002";
    private static final String OTHER_PREFIX = "env XDG_RUNTIME_DIR=/run/user/" + OTHER + " ";
    private static final UnitManager OTHER_MANAGER = new UnitManager(OTHER);

    private static void assertAllAddressOther(StopFixture host) {
        assertThat(host.commands).isNotEmpty().allSatisfy(command -> assertThat(command).startsWith(OTHER_PREFIX));
        assertThat(host.commands).noneMatch(command -> command.startsWith("systemctl") || command.startsWith("systemd-run"));
    }

    @Test
    void theIdentityCheckedStopReadsStopsAndResetsUnderTheGivenManager() {
        var host = new StopFixture();

        host.identities.holding(StopFixture.STARTED);
        IdentityStop.identityStop(host, OTHER_MANAGER, host.identities).stop(StopFixture.TICKET).unwrap();

        assertThat(host.commands).hasSize(4);
        assertAllAddressOther(host);
    }

    @Test
    void theStartAndTheControlGroupReadBackAndTheRefusalStopAllAddressTheGivenManager() {
        var host = new StopFixture().showing(UnitShowFixture.identified(StopFixture.FRAGMENT,
                                                                         StopFixture.INVOCATION,
                                                                         "/system.slice/temper-job-t00000000001.service"));
        var argv = UnitArgv.unitArgv(OTHER, UnitFixture.SCRIPT).unwrap();

        var result = UnitFixture.started(UnitStarter.unitStarter(host, OTHER_MANAGER, argv, host.identities, IdentityStop.identityStop(host, OTHER_MANAGER, host.identities), BookFixture.AGENT_CG, id -> Result.success(Option.none())), UnitFixture.offer("build", 2 * UnitFixture.GIB));

        assertThat(UnitFixture.causeOf(result)).isInstanceOf(UnitError.CgroupMisplaced.class);
        assertThat(host.commands).hasSize(6);
        assertAllAddressOther(host);
    }

    @Test
    void anArgvBuiltForAnotherManagerIsRefusedBeforeAnythingRuns() {
        var host = new StopFixture();
        var argv = UnitArgv.unitArgv(OTHER, UnitFixture.SCRIPT).unwrap();

        var result = UnitFixture.started(UnitStarter.unitStarter(host, StopFixture.MANAGER, argv, host.identities, IdentityStop.identityStop(host, StopFixture.MANAGER, host.identities), BookFixture.AGENT_CG, id -> Result.success(Option.none())), UnitFixture.offer("build", 2 * UnitFixture.GIB));

        assertThat(UnitFixture.causeOf(result)).isInstanceOf(UnitError.ManagerMismatch.class);
        assertThat(host.commands).isEmpty();
    }

    @Test
    void aManagerOfNoUidIsRefused() {
        assertThatThrownBy(() -> new UnitManager("")).hasMessageContaining("Not a numeric uid");
        assertThatThrownBy(() -> new UnitManager("1001/../0")).hasMessageContaining("Not a numeric uid");
    }
}
