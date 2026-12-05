package org.pragmatica.temper.v2.temperd.fleet;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 Invariant B, "Host silence is derived from `max(last_poll, controller_started_at)`", breaking input "no poll for `T`":
/// `GET /api/v1/hosts` derives the state on every read from the rows. A live host with no poll for more than `T` (60 s) is `stale`;
/// its cause comes from the order of the tunnel event and the last poll: a tunnel event newer than the poll is `tunnel-down`, an older
/// one (or none) is `agent-silent`. A host that polled within `T`, and one that is not live, is not stale.
class HostSilentDerivedTest extends FleetTestBase {
    @Test
    void aLiveHostSilentPastT_isStale_agentSilent() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 120, 1000);

        assertThat(host(HOST_A).path("stale").asBoolean()).isTrue();
        assertThat(host(HOST_A).path("cause").asString()).isEqualTo("agent-silent");
    }

    @Test
    void aTunnelEventNewerThanTheLastPoll_isTunnelDown() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, "ACTIVE", 120, 1000, List.of(), List.of(), tunnelDown(30));

        assertThat(host(HOST_A).path("stale").asBoolean()).isTrue();
        assertThat(host(HOST_A).path("cause").asString()).isEqualTo("tunnel-down");
        assertThat(host(HOST_A).path("tunnel_event").asString()).isEqualTo("down(failed)");
    }

    @Test
    void aTunnelEventOlderThanTheLastPoll_isAgentSilent() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, "ACTIVE", 100, 1000, List.of(), List.of(), tunnelDown(300));

        assertThat(host(HOST_A).path("cause").asString()).isEqualTo("agent-silent");
    }

    @Test
    void aHostThatPolledWithinT_isNotStale() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 5, 1000);

        assertThat(host(HOST_A).path("stale").asBoolean()).isFalse();
        assertThat(FleetTestBase.absent(host(HOST_A), "cause")).isTrue();
    }

    @Test
    void aRetiredHostThatIsSilent_isNotStale() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, "RETIRED", 600, 1000, List.of(), List.of(), null);

        assertThat(host(HOST_A).path("state").asString()).isEqualTo("RETIRED");
        assertThat(host(HOST_A).path("stale").asBoolean()).isFalse();
    }

    @Test
    void theHostsRead_isRefusedToAKeyWithoutTheSubmitRole() throws Exception {
        assertThat(get("/api/v1/hosts", keyOf(HOST_A)).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/alarms", keyOf(HOST_A)).statusCode()).isEqualTo(403);
    }
}
