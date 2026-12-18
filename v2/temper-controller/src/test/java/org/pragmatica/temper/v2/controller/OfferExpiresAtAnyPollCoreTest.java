package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 4 (S3.md) and AD8. Breaking input: a host dead after an offer. The offer older than `K` returns to `WAITING` at any
/// poll or read with no word from the agent, and another host's poll then gets it; a waiting ticket past its queue deadline
/// seals `EXPIRED` at the same read. Removing the expiry leaves the row `OFFERED` forever. The Terra IT
/// `OfferExpiresAtAnyPollTest` is a later lane's.
class OfferExpiresAtAnyPollCoreTest {
    private final Ticket offer = offered("t00000000001", "h1", 1, 1, 0);

    @Test
    void anOfferWithinK_staysOffered_theBoundIncluded() {
        assertThat(offer.lapsed(clock(0, 15)).state()).isInstanceOf(Offered.class);
    }

    @Test
    void anOfferOlderThanK_returnsToWaiting_atAnyRead() {
        assertThat(offer.lapsed(clock(0, 16)).state()).isEqualTo(Waiting.waitingSince(at(16)));
    }

    @Test
    void aPollOfAnotherHost_takesTheLapsedOffer_withTheNextSeq() {
        var h2 = active("h2", 10, 1, 15);
        var fleet = Fleet.fleet(List.of(active("h1", 10, 1, 0), h2));
        var round = (Answered) PollRound.round(h2, emptyPoll(1, 10, 10), List.of(offer), fleet, clock(0, 16));

        assertThat(round.changed()).hasSize(1);
        assertThat(round.changed().getFirst().state()).isEqualTo(Offered.offered(host("h2"), 1, 2, at(16)));
        assertThat(round.admission().offers()).hasSize(1);
    }

    @Test
    void theOldHostsLateAccept_afterTheOfferLapsedAndWasReoffered_failsTheCas() {
        var reoffered = offer.lapsed(clock(0, 16)).offeredTo(host("h2"), 1, at(16));

        assertThat(reoffered.accepted(host("h1"), 1, 1, at(0))).isEqualTo(reoffered);
    }

    @Test
    void aWaitingTicketPastItsDeadline_sealsExpired() {
        var expiring = Ticket.waiting(Fixtures.submission("t00000000002", 0, 1, 0, 100));

        assertThat(expiring.lapsed(clock(0, 100)).state()).isEqualTo(Waiting.waiting());
        assertThat(expiring.lapsed(clock(0, 101)).state()).isEqualTo(sealedWith(Verdict.Expired.expired(), at(101), TicketCause.EXPIRED));
    }

    @Test
    void aRunningTicket_isNeverExpiredByTheQueueDeadline() {
        var running = running("t00000000001", "h1", 1);

        assertThat(running.lapsed(clock(0, 99999))).isEqualTo(running);
    }
}
