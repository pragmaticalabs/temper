package org.pragmatica.temper.v2.agent;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.unit.UnitSettle;
import org.pragmatica.temper.v2.agent.unit.UnitStatus;
import org.pragmatica.temper.v2.agent.window.OwnSnapshot;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/// C-398b: the seal's stop of a parked unit is the release's identity-checked stop (name, `FragmentPath`, `InvocationID`); it stops only a unit whose main process exited (`active`/`exited`); a stop that fails or is refused is its own
/// named cause, apart from the missing copy and the hang guard. Over the real `IdentityStop` on a fake host.
class UnitSettleTest {
    private static final String PARKED = UnitShowFixture.identified(StopFixture.FRAGMENT, StopFixture.INVOCATION, StopFixture.CGROUP).replace("SubState=running", "SubState=exited").replace("ExecMainExitTimestamp=", "ExecMainExitTimestamp=" + UnitShowFixture.EXITED);
    private static final Clock NOW = Clock.fixed(Instant.parse("2026-12-04T20:49:31Z"), ZoneOffset.UTC);

    private static Result<Unit> settled(StopFixture host, String show) {
        var status = UnitStatus.unitStatus(StopFixture.NAME, org.pragmatica.temper.v2.agent.seam.UnitProperties.unitProperties(show).unwrap()).unwrap();

        return UnitSettle.unitSettle(IdentityStop.identityStop(host, StopFixture.MANAGER, host.identities), NOW).settled(StopFixture.TICKET, status);
    }

    private static Cause cause(Result<Unit> result) {
        return result.fold(c -> c, done -> org.pragmatica.lang.utils.Causes.cause("settled"));
    }

    @Test
    void aParkedUnitWithTheRecordedIdentityIsStopped() {
        var host = new StopFixture().showing(PARKED);
        host.identities.holding(StopFixture.STARTED);

        assertThat(settled(host, PARKED).isSuccess()).isTrue();
        assertThat(host.stopped()).isTrue();
    }

    @Test
    void aUnitOfAnotherInvocationIsNeverStoppedAndIsTheStopFailedCause() {
        var host = new StopFixture().showing(PARKED);
        host.identities.holding(UnitIdentity.unitIdentity(StopFixture.NAME, StopFixture.FRAGMENT, "ffffffffffffffffffffffffffffffff").unwrap());

        var failure = cause(settled(host, PARKED));

        assertThat(failure).isInstanceOf(UnitSettle.StopFailed.class);
        assertThat(failure.message()).contains(UnitSettle.STOP_FAILED);
        assertThat(host.stopped()).as("a stop ran").isFalse();
    }

    @Test
    void aStopThatFailsIsTheStopFailedCause() {
        var host = new StopFixture().showing(PARKED).stopExits(1);
        host.identities.holding(StopFixture.STARTED);

        assertThat(cause(settled(host, PARKED))).isInstanceOf(UnitSettle.StopFailed.class);
    }

    @Test
    void aStillRunningUnitIsNotStoppedItIsWaitedFor() {
        var running = UnitShowFixture.identified(StopFixture.FRAGMENT, StopFixture.INVOCATION, StopFixture.CGROUP).replace("ExecMainExitTimestamp=", "ExecMainExitTimestamp=" + UnitShowFixture.EXITED);
        var host = new StopFixture().showing(running);
        host.identities.holding(StopFixture.STARTED);

        assertThat(cause(settled(host, running))).isInstanceOf(OwnSnapshot.Pending.class);
        assertThat(host.stopped()).isFalse();
    }
}
