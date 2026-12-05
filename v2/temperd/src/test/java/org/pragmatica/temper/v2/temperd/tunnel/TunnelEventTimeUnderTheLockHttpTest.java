package org.pragmatica.temper.v2.temperd.tunnel;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.temperd.LockWaits;

import static org.assertj.core.api.Assertions.assertThat;


/// A transaction that takes a row lock decides with a time taken after it holds it. Breaking input: the `hosts` rows are held by
/// another connection while a tunnel post waits for its host row, and the holder ends only after the database shows the post's
/// backend blocked by it ([LockWaits]; a deadline is a failure). The event's time is the time after the wait, not the time
/// the call arrived.
class TunnelEventTimeUnderTheLockHttpTest extends TunnelTestBase {
    @Test
    void starting_waitingForTheHostRow_isStampedWithTheTimeItGotIt() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 120);
        Instant observed;

        try (var held = holdHosts()) {
            var pending = tunnelLater(HOST_A, "starting");

            observed = LockWaits.awaitBlockedBy(jdbcUrl(), LockWaits.backendOf(held));
            assertThat(pending.isDone()).as("the post waits for the host row").isFalse();
            held.commit();
            assertThat(pending.join().statusCode()).isEqualTo(200);
        }

        assertThat(Instant.parse(host(HOST_A).path("tunnel_event_at").asString())).isAfterOrEqualTo(observed);
    }
}
