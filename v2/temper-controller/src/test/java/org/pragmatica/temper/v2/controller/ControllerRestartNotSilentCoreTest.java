package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 5 (S3.md). Breaking input: a controller restart longer than `T`. Silence counts from `max(last_poll,
/// controller_started_at)`, so a host that polled long before the restart is not silent until `T` after it. Deriving silence
/// from `last_poll` alone would mark every host silent at once. The Terra IT `ControllerRestartNotSilentTest` is a later lane's.
class ControllerRestartNotSilentCoreTest {
    private final Host polledLongAgo = active("h1", 10, 1, 0);

    @Test
    void justAfterARestartLongerThanT_theHostIsNotSilent() {
        assertThat(HostSilence.silence(polledLongAgo, clock(3600, 3630))).isEqualTo(Option.none());
        assertThat(HostSilence.stale(polledLongAgo, clock(3600, 3660))).isFalse();
    }

    @Test
    void TAfterTheRestart_withoutAPoll_theHostIsSilent() {
        assertThat(HostSilence.silence(polledLongAgo, clock(3600, 3661))).isEqualTo(Option.some(SilenceCause.AGENT_SILENT));
    }

    @Test
    void aPollAfterTheRestart_countsFromThePoll() {
        var polled = active("h1", 10, 1, 3650);

        assertThat(HostSilence.silence(polled, clock(3600, 3710))).isEqualTo(Option.none());
        assertThat(HostSilence.silence(polled, clock(3600, 3711))).isEqualTo(Option.some(SilenceCause.AGENT_SILENT));
    }

    @Test
    void aRunningTicket_ofAHostThatPolledBeforeTheRestart_isNotDisplayedSilent() {
        var fleet = Fleet.fleet(List.of(polledLongAgo));

        assertThat(HostSilence.ticketSilence(running("t00000000001", "h1", 1), fleet, clock(3600, 3630))).isEqualTo(Option.none());
    }
}
