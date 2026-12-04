package org.pragmatica.temper.v2.temperd.tunnel;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// A transaction that takes a row lock decides with a time taken after it holds it. Breaking input: the `hosts` rows are held by
/// another connection for 3 s while a tunnel post waits for its host row. The event's time is the time after the wait, not the time
/// the call arrived.
class TunnelEventTimeUnderTheLockHttpTest extends TunnelTestBase {
    private static final long HELD_MILLIS = 3_000;

    @Test
    void starting_waitingForTheHostRow_isStampedWithTheTimeItGotIt() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 120);
        var begun = Instant.now();

        try (var held = holdHosts()) {
            var pending = tunnelLater(HOST_A, "starting");

            Thread.sleep(HELD_MILLIS);
            held.commit();
            assertThat(pending.join().statusCode()).isEqualTo(200);
        }

        assertThat(Instant.parse(host(HOST_A).path("tunnel_event_at").asString())).isAfterOrEqualTo(begun.plusMillis(HELD_MILLIS - 1_000));
    }
}
