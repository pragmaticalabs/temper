package org.pragmatica.temper.v2.temperd.tunnel;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// FI42, "The tunnel never reads up before it works": nothing posts `up`, the only proof that the forward works end to end is a poll
/// arriving through it (design 5.3). Breaking input: a forced restart loop, `starting`, `down(failed)`, `starting`, ... with no poll in
/// between. The reads are `GET /api/v1/hosts` (the host's `tunnel_event`, `stale`, `cause`) and `GET /api/v1/alarms` (`host-stale(h)`):
/// every read in the loop is `starting` or `down(failed)`, stale, with the cause `tunnel-down`, never `up`. After a poll from that host
/// the same read shows it not stale with no cause: that is the derived `up`, written nowhere.
class TunnelNeverUpBeforePollTest extends TunnelTestBase {
    private static final int LOOPS = 5;

    @Test
    void aRestartLoop_readsStartingOrDownAndTunnelDownNeverUp_andAPollMakesItUp() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 120);

        for (var turn = 0; turn < LOOPS; turn++) {
            assertThat(tunnel(HOST_A, TUNNEL_KEY, "starting").statusCode()).isEqualTo(200);
            assertSilentBy("starting");
            assertThat(tunnel(HOST_A, TUNNEL_KEY, "down(failed)").statusCode()).isEqualTo(200);
            assertSilentBy("down(failed)");
        }

        assertThat(poll().statusCode()).as("the host polls through the tunnel").isEqualTo(200);
        assertThat(host(HOST_A).path("stale").asBoolean()).as("up: polled after the last tunnel event").isFalse();
        assertThat(absent(host(HOST_A), "cause")).isTrue();
        assertThat(alarmIds()).doesNotContain("host-stale(" + HOST_A + ")");
        assertThat(host(HOST_A).path("tunnel_event").asString()).as("the stored event is still an event, never up").isEqualTo("down(failed)");
        assertThat(query("SELECT tunnel::text FROM hosts WHERE name = '" + HOST_A + "'")).doesNotContain("\"up\"");
    }

    private void assertSilentBy(String event) throws Exception {
        var served = host(HOST_A);

        assertThat(served.path("tunnel_event").asString()).isEqualTo(event);
        assertThat(served.path("stale").asBoolean()).isTrue();
        assertThat(served.path("cause").asString()).isEqualTo("tunnel-down");
        assertThat(alarmIds()).contains("host-stale(" + HOST_A + ")");
        assertThat(query("SELECT tunnel::text FROM hosts WHERE name = '" + HOST_A + "'")).doesNotContain("\"up\"");
    }
}
