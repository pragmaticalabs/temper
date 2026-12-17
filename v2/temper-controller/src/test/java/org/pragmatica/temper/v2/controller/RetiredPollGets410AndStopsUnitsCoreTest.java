package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.ControllerError.HostTransitionRefused;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 6 "Retire stops a live host's work" (S3.md). Breaking input: `retire` of a host that still polls. Its next poll is
/// answered `410` with nothing read or written; its `RUNNING` tickets seal `LOST(host-retired)` in the retire's transaction,
/// its `OFFERED` ones are left to `K`. The agent stopping units is S2's. The Terra IT `RetiredPollGets410AndStopsUnitsTest`
/// is a later lane's.
class RetiredPollGets410AndStopsUnitsCoreTest {
    private final Host retired = active("h1", 10, 1, 0).retired().unwrap();

    @Test
    void retireOfALiveHost_turnsItRetired() {
        assertThat(retired.state()).isEqualTo(HostState.RETIRED);
        assertThat(retired.liveEpoch().isEmpty()).isTrue();
    }

    @Test
    void theRetiredHostsPoll_isGone_andNothingElseIsDone() {
        var outcome = PollRound.round(retired, emptyPoll(1, 10, 10), List.of(waiting("t00000000001", 0, 1)), Fleet.fleet(List.of(retired)), clock(0, 10));

        assertThat(outcome).isInstanceOf(PollRound.Gone.class);
    }

    @Test
    void theHostsRunningTickets_sealLostHostRetired() {
        var lost = running("t00000000001", "h1", 1).retiredFrom(host("h1"), at(5));

        assertThat(lost.state()).isEqualTo(sealedWith(Verdict.Lost.lost(LostReason.HOST_RETIRED), at(5), TicketCause.ORPHANED));
    }

    @Test
    void anOfferedTicket_andAnotherHostsRunningTicket_areLeftAlone() {
        var offered = offered("t00000000001", "h1", 1, 1, 0);
        var elsewhere = running("t00000000002", "h2", 1);

        assertThat(offered.retiredFrom(host("h1"), at(5))).isEqualTo(offered);
        assertThat(elsewhere.retiredFrom(host("h1"), at(5))).isEqualTo(elsewhere);
    }

    @Test
    void retireOfARetiredOrNewHost_hasNoRow() {
        assertThat(failureOf(retired.retired())).isInstanceOf(HostTransitionRefused.class);
        assertThat(failureOf(Host.newHost(host("h9"), 10).retired())).isInstanceOf(HostTransitionRefused.class);
    }
}
