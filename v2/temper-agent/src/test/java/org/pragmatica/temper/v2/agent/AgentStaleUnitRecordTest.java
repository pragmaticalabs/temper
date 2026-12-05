package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.unit.UnitError;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// D2747 (`agent-stop`): the agent restarted while job X's record names its unit; a unit of that name is loaded with another
/// `FragmentPath` or `InvocationID` (a stand-in for another v2 job). Cancel, deadline and release each go through the one stop,
/// and none of them stops that unit.
class AgentStaleUnitRecordTest {
    private static StopFixture host(String fragment, String invocation) {
        var host = new StopFixture().showing(UnitShowFixture.identified(fragment, invocation, StopFixture.CGROUP));

        host.identities.holding(StopFixture.STARTED);
        return host;
    }

    private static IdentityStop stopOf(StopFixture host) {
        return IdentityStop.identityStop(host, StopFixture.MANAGER, host.identities);
    }

    @Test
    void aUnitOfTheSameNameWithAnotherFragmentPathIsNotStopped() {
        var host = host("/run/user/1002/systemd/transient/temper-job-t00000000001.service", StopFixture.INVOCATION);

        var result = stopOf(host).stop(StopFixture.TICKET);

        assertThat(UnitFixture.causeOf(result)).isInstanceOf(UnitError.IdentityMismatch.class);
        assertThat(host.stopped()).isFalse();
    }

    @Test
    void aUnitOfTheSameNameWithAnotherInvocationIdIsNotStopped() {
        var host = host(StopFixture.FRAGMENT, "ffffffffffffffffffffffffffffffff");

        var result = stopOf(host).stop(StopFixture.TICKET);

        assertThat(UnitFixture.causeOf(result)).isInstanceOf(UnitError.IdentityMismatch.class);
        assertThat(host.stopped()).isFalse();
    }

    @Test
    void theRecordedNameMustBeTheTicketsUnit() {
        var host = new StopFixture();
        host.identities.holding(UnitIdentity.unitIdentity("temper-job-t00000000002", StopFixture.FRAGMENT, StopFixture.INVOCATION)
                                                                                .unwrap());

        var result = stopOf(host).stop(StopFixture.TICKET);

        assertThat(UnitFixture.causeOf(result)).isInstanceOf(UnitError.IdentityMismatch.class);
        assertThat(host.stopped()).isFalse();
    }

    @Test
    void releaseOfASealedTicketGoesThroughTheSameCheck(@TempDir Path root) {
        var host = host("/run/user/1002/systemd/transient/temper-job-t00000000001.service", StopFixture.INVOCATION);
        var fixture = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0))
                                 .alreadySealed("{}")
                                 .stopWith(stopOf(host));

        var released = fixture.sealer().release(SealFixture.TICKET);

        assertThat(UnitFixture.causeOf(released)).isInstanceOf(UnitError.IdentityMismatch.class);
        assertThat(host.stopped()).isFalse();
    }
}
