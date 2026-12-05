package org.pragmatica.temper.v2.agent;

import org.pragmatica.temper.v2.agent.unit.IdentityStop;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// A status that cannot be read, or an identity that cannot be read, is never a match: no stop and no reset-failed, and a typed
/// failure (never a success that leaves the unit running unseen).
class UnreadableStatusNeverStopsTest {
    private static StopFixture matching() {
        var host = new StopFixture();

        host.identities.holding(StopFixture.STARTED);
        return host;
    }

    private static void assertRefused(StopFixture host) {
        var result = IdentityStop.identityStop(host, StopFixture.MANAGER, host.identities).stop(StopFixture.TICKET);

        assertThat(result.isFailure()).isTrue();
        assertThat(host.stopped()).isFalse();
    }

    @Test
    void aShowThatCannotBeRun() {
        assertRefused(matching().cannotRun(" show "));
    }

    @Test
    void aShowThatSaysNothingParsable() {
        assertRefused(matching().showing("this is not a unit\n"));
    }

    @Test
    void aLoadedUnitWithNoInvocationIdProperty() {
        assertRefused(matching().showing(UnitShowFixture.identified(StopFixture.FRAGMENT, StopFixture.INVOCATION, StopFixture.CGROUP)
                                                         .replace("InvocationID=" + StopFixture.INVOCATION + "\n", "")));
    }

    @Test
    void aLoadedUnitWhoseInvocationIdIsEmpty() {
        assertRefused(matching().showing(UnitShowFixture.identified(StopFixture.FRAGMENT, "", StopFixture.CGROUP)));
    }

    @Test
    void anIdentityFileThatCannotBeRead() {
        var host = new StopFixture();
        host.identities.unreadable();

        assertRefused(host);
        assertThat(host.commands).isEmpty();
    }
}
