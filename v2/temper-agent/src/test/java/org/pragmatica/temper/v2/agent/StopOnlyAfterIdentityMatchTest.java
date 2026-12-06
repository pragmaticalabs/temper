package org.pragmatica.temper.v2.agent;

import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.unit.UnitError;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The stop reads the unit once, compares name, `FragmentPath` and `InvocationID` against `unit.json`, and only then stops it and
/// resets its failed state: the commands, in order, are the proof.
class StopOnlyAfterIdentityMatchTest {
    private static StopFixture matching() {
        var host = new StopFixture();

        host.identities.holding(StopFixture.STARTED);
        return host;
    }

    private static IdentityStop stopOf(StopFixture host) {
        return IdentityStop.identityStop(host, StopFixture.MANAGER, host.identities);
    }

    @Test
    void aMatchingUnitIsShownOnceThenStoppedThenResetFailed() {
        var host = matching();

        stopOf(host).stop(StopFixture.TICKET).unwrap();

        assertThat(host.commands).hasSize(3);
        assertThat(host.commands.get(0)).startsWith(StopFixture.CTL + "show").contains("FragmentPath", "InvocationID").endsWith("temper-job-t00000000001");
        assertThat(host.commands.get(1)).isEqualTo(StopFixture.CTL + "stop temper-job-t00000000001");
        assertThat(host.commands.get(2)).isEqualTo(StopFixture.CTL + "reset-failed temper-job-t00000000001");
    }

    @Test
    void aTicketWithNoRecordedIdentityRunsNoCommandAtAll() {
        var host = new StopFixture();

        var result = stopOf(host).stop(StopFixture.TICKET);

        assertThat(UnitFixture.causeOf(result)).isInstanceOf(UnitError.NoIdentity.class);
        assertThat(host.commands).isEmpty();
    }

    @Test
    void aUnitThatIsNotLoadedIsReleasedWithNothingToStop() {
        var host = matching().showing(UnitShowFixture.notFound());

        stopOf(host).stop(StopFixture.TICKET).unwrap();

        assertThat(host.stopped()).isFalse();
    }

    @Test
    void aStopThatFailsIsNotFollowedByAReset() {
        var host = matching().stopExits(1);

        var result = stopOf(host).stop(StopFixture.TICKET);

        assertThat(result.isFailure()).isTrue();
        assertThat(host.commands).noneMatch(command -> command.contains("reset-failed"));
    }

    @Test
    void aRecordedIdentityOfAnotherNameIsNeverMatched() {
        var host = new StopFixture();
        host.identities.holding(UnitIdentity.unitIdentity("temper-job-t00000000009", StopFixture.FRAGMENT, StopFixture.INVOCATION).unwrap());

        stopOf(host).stop(StopFixture.TICKET);

        assertThat(host.stopped()).isFalse();
    }
}
