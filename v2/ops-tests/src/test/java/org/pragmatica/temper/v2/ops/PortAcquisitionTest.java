package org.pragmatica.temper.v2.ops;

import java.net.BindException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// `PortAcquisition`'s contract (#432): a listener stays held, a hand-off re-picks when the attempt reports a foreign owner, and gives up with a clear failure after `TRIES`.
class PortAcquisitionTest {
    @Test
    void aListenerHoldsItsPort() throws Exception {
        try (var held = PortAcquisition.listener()) {
            assertThatThrownBy(() -> new ServerSocket(held.getLocalPort(), 1, InetAddress.getLoopbackAddress()).close()).isInstanceOf(BindException.class);
        }
    }

    @Test
    void aHandOffRepicksUntilTheAttemptProvesOwnership() throws Exception {
        var calls = new AtomicInteger();
        var got = PortAcquisition.handOff("test consumer", (port, note) -> {
            if (calls.incrementAndGet() < 3) {
                note.accept("a stranger holds it");

                return Optional.empty();
            }

            return Optional.of(port);
        });

        assertThat(calls).hasValue(3);
        assertThat(got).isPositive();
    }

    @Test
    void aHandOffThatNeverProvesOwnership_failsClearlyAfterTheBoundWithEveryNote() {
        var calls = new AtomicInteger();

        assertThatThrownBy(() -> PortAcquisition.handOff("test consumer", (port, note) -> {
            note.accept("try " + calls.incrementAndGet());

            return Optional.empty();
        })).isInstanceOf(AssertionError.class)
           .hasMessageContaining("test consumer did not come up on any of " + PortAcquisition.TRIES + " ports")
           .hasMessageContaining("try " + PortAcquisition.TRIES);
        assertThat(calls).hasValue(PortAcquisition.TRIES);
    }
}
