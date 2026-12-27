package org.pragmatica.temper.v2.temperd.tunnel;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// The tunnel route (design 5.3, 11.1): `POST /api/v1/hosts/{h}/tunnel`, role `tunnel`, body `starting` or `down(<result>)`.
/// It records the event and its time (the controller's clock, read under the host row lock) in the host row and nothing else.
/// Breaking inputs: `up` (not a wire value: it is derived), an unknown host, every other role's key, a malformed result.
class TunnelRouteHttpTest extends TunnelTestBase {
    private static final String PATH = "/api/v1/hosts/";

    @Test
    void starting_recordsTheEventAndTheControllerTime_andLeavesThePollFieldsAlone() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 120);
        var polled = query("SELECT last_poll::text || report::text FROM hosts WHERE name = '" + HOST_A + "'");
        var before = Instant.now();
        var answer = tunnel(HOST_A, TUNNEL_KEY, "starting");
        var after = Instant.now();

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(host(HOST_A).path("tunnel_event").asString()).isEqualTo("starting");
        assertThat(Instant.parse(host(HOST_A).path("tunnel_event_at").asString())).isBetween(before.minusMillis(1), after.plusMillis(1));
        assertThat(query("SELECT last_poll::text || report::text FROM hosts WHERE name = '" + HOST_A + "'")).as("the poll's fields").isEqualTo(polled);
    }

    @Test
    void down_recordsTheResult_andTheLatestEventWins() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 120);

        assertThat(tunnel(HOST_A, TUNNEL_KEY, "starting").statusCode()).isEqualTo(200);
        assertThat(tunnel(HOST_A, TUNNEL_KEY, "down(exit-code)").statusCode()).isEqualTo(200);
        assertThat(host(HOST_A).path("tunnel_event").asString()).isEqualTo("down(exit-code)");
    }

    @Test
    void anythingButStartingOrDownOfAResult_isRefusedAndNothingIsWritten() throws Exception {
        insertHost(HOST_A, 120);
        var rows = hostRows();

        for (var body : List.of("up", "UP", "up(success)", "Starting", "starting ", "starting\ndown(failed)", "down", "down()", "down(a b)", "down(x))",
                                "down(failed", "", " ", "{\"event\":\"starting\"}")) {
            assertThat(tunnel(HOST_A, TUNNEL_KEY, body).statusCode()).as("body [%s]", body).isEqualTo(400);
            assertThat(hostRows()).as("nothing written by [%s]", body).isEqualTo(rows);
        }
    }

    @Test
    void anUnknownHost_is404AndNothingIsWritten() throws Exception {
        insertHost(HOST_A, 120);
        assertThat(tunnel(HOST_A, TUNNEL_KEY, "starting").statusCode()).as("the route exists for a known host").isEqualTo(200);
        var rows = hostRows();

        assertThat(tunnel(HOST_B, TUNNEL_KEY, "starting").statusCode()).isEqualTo(404);
        assertThat(tunnel(HOST_B, TUNNEL_KEY, "down(failed)").statusCode()).isEqualTo(404);
        assertThat(hostRows()).isEqualTo(rows);
        assertThat(query("SELECT count(*) FROM hosts")).isEqualTo("1");
    }

    @Test
    void anAgentASubmitAndAnAdminKey_areRefusedAndNothingIsWritten() throws Exception {
        insertHost(HOST_A, 120);
        var rows = hostRows();

        for (var key : List.of(SUBMIT_KEY, ADMIN_KEY)) {
            assertThat(tunnel(HOST_A, key, "starting").statusCode()).as("key %s", key).isEqualTo(403);
            assertThat(hostRows()).isEqualTo(rows);
        }
        assertThat(tunnel(HOST_A, AGENT_KEY, "starting").statusCode()).as("a builder key").isEqualTo(401);
        assertThat(hostRows()).isEqualTo(rows);
    }

    @Test
    void theTunnelKey_readsNothingAndPollsNothing() throws Exception {
        assertThat(get("/api/v1/hosts", TUNNEL_KEY).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/alarms", TUNNEL_KEY).statusCode()).isEqualTo(403);
    }
}
