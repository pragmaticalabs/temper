package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 5 "Host silence is derived ..." (IB5, S3.md). Breaking input: no poll for `T` (60 s, the bound included). The cause is
/// from the order of the tunnel event and the last poll: `tunnel-down` only when the event is newer than the poll, else
/// `agent-silent`. The Terra IT `HostSilentDerivedTest` is a later lane's.
class HostSilentDerivedCoreTest {
    private final Host polled = active("h1", 10, 1, 0);

    @Test
    void aPollWithinT_isNotSilent_theBoundIncluded() {
        assertThat(HostSilence.silence(polled, clock(0, 60))).isEqualTo(Option.none());
    }

    @Test
    void noPollForT_isSilent_agentSilent() {
        assertThat(HostSilence.silence(polled, clock(0, 61))).isEqualTo(Option.some(SilenceCause.AGENT_SILENT));
    }

    @Test
    void aTunnelEventNewerThanTheLastPoll_isTunnelDown() {
        var down = polled.withTunnel(TunnelEvent.down("exit-code", at(30)));

        assertThat(HostSilence.silence(down, clock(0, 61))).isEqualTo(Option.some(SilenceCause.TUNNEL_DOWN));
    }

    @Test
    void aTunnelEventOlderThanTheLastPoll_orAtItsInstant_isAgentSilent() {
        var older = active("h1", 10, 1, 40).withTunnel(TunnelEvent.starting(at(30)));
        var same = active("h1", 10, 1, 30).withTunnel(TunnelEvent.down("signal", at(30)));

        assertThat(HostSilence.silence(older, clock(0, 101))).isEqualTo(Option.some(SilenceCause.AGENT_SILENT));
        assertThat(HostSilence.silence(same, clock(0, 91))).isEqualTo(Option.some(SilenceCause.AGENT_SILENT));
    }

    @Test
    void aHostThatNeverPolled_isSilentFromTheControllersStart_withTheTunnelCauseWhenOneIsRecorded() {
        var never = Host.newHost(host("h1"), 10);

        assertThat(HostSilence.silence(never, clock(0, 60))).isEqualTo(Option.none());
        assertThat(HostSilence.silence(never, clock(0, 61))).isEqualTo(Option.some(SilenceCause.AGENT_SILENT));
        assertThat(HostSilence.silence(never.withTunnel(TunnelEvent.starting(at(5))), clock(0, 61)))
            .isEqualTo(Option.some(SilenceCause.TUNNEL_DOWN));
    }

    @Test
    void staleIsALiveHostThatIsSilent_aRetiredHostIsNot() {
        assertThat(HostSilence.stale(polled, clock(0, 61))).isTrue();
        assertThat(HostSilence.stale(polled, clock(0, 60))).isFalse();
        assertThat(HostSilence.stale(inState(polled, HostState.RETIRED), clock(0, 61))).isFalse();
    }

    @Test
    void theDisplayedStateOfARunningTicket_carriesTheCause() {
        var fleet = Fleet.fleet(List.of(polled.withTunnel(TunnelEvent.down("exit-code", at(30)))));
        var ticket = running("t00000000001", "h1", 1);

        assertThat(HostSilence.displayState(ticket, fleet, clock(0, 61))).isEqualTo("RUNNING(host-silent: tunnel-down)");
        assertThat(HostSilence.displayState(ticket, fleet, clock(0, 50))).isEqualTo("RUNNING(h1, 1)");
    }
}
