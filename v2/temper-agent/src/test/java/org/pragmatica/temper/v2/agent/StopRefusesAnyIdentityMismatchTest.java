package org.pragmatica.temper.v2.agent;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.unit.UnitError;

import static org.assertj.core.api.Assertions.assertThat;

/// C-FAST-P3A failure input 6: a cancel of a unit whose identity (name, `FragmentPath`, `InvocationID`) differs from `unit.json` is
/// refused with the typed mismatch and nothing is stopped or reset (IdentityStop, unchanged). One test per field.
class StopRefusesAnyIdentityMismatchTest {
    private static void refused(UnitIdentity recorded) {
        var host = new StopFixture();
        host.identities.holding(recorded);

        var stopped = IdentityStop.identityStop(host, StopFixture.MANAGER, host.identities).stop(StopFixture.TICKET);

        assertThat(stopped.isFailure()).as("the stop").isTrue();
        stopped.onSuccess(done -> {}).onFailure(cause -> assertThat(cause).isInstanceOf(UnitError.IdentityMismatch.class));
        assertThat(host.stopped()).as("a stop ran").isFalse();
        assertThat(host.commands).as("only the one show ran").hasSize(1);
    }

    @Test
    void aDifferentNameIsRefused() {
        refused(UnitIdentity.unitIdentity("temper-job-t00000000009", StopFixture.FRAGMENT, StopFixture.INVOCATION).unwrap());
    }

    @Test
    void aDifferentFragmentPathIsRefused() {
        refused(UnitIdentity.unitIdentity(StopFixture.NAME, "/run/user/1001/systemd/transient/other.service", StopFixture.INVOCATION).unwrap());
    }

    @Test
    void aDifferentInvocationIdIsRefused() {
        refused(UnitIdentity.unitIdentity(StopFixture.NAME, StopFixture.FRAGMENT, "ffffffffffffffffffffffffffffffff").unwrap());
    }
}
