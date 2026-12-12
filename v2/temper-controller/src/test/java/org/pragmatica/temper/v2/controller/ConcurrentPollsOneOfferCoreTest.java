package org.pragmatica.temper.v2.controller;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.at;
import static org.pragmatica.temper.v2.controller.Fixtures.host;
import static org.pragmatica.temper.v2.controller.Fixtures.offered;

/// Row 1 "One runner" (S3.md): the CAS `OFFERED(h,epoch,seq) -> RUNNING(h,epoch)`. Breaking input: two polls racing for one
/// offer, here as two CAS attempts on the one row, in both orders. The Terra IT `ConcurrentPollsOneOfferTest` is a later lane's.
class ConcurrentPollsOneOfferCoreTest {
    private final Ticket offer = offered("t00000000001", "h1", 1, 1, 0);

    @Test
    void theMatchingAccept_winsTheOffer() {
        assertThat(offer.accepted(host("h1"), 1, 1, at(0))
                        .state()).isEqualTo(Running.running(host("h1"), 1, false, Option.some(at(0))));
    }

    @Test
    void aSecondHostsAccept_afterTheFirstWon_changesNothing() {
        var won = offer.accepted(host("h1"), 1, 1, at(0));

        assertThat(won.accepted(host("h2"), 1, 1, at(0))).isEqualTo(won);
    }

    @Test
    void theOtherHostsAccept_firstOnTheOffer_isNotTheOffersHost() {
        assertThat(offer.accepted(host("h2"), 1, 1, at(0))).isEqualTo(offer);
    }

    @Test
    void anAcceptWithAnotherSeq_changesNothing() {
        assertThat(offer.accepted(host("h1"), 1, 2, at(0))).isEqualTo(offer);
    }

    @Test
    void anAcceptFromAnotherEpoch_changesNothing() {
        assertThat(offer.accepted(host("h1"), 2, 1, at(0))).isEqualTo(offer);
    }

    @Test
    void anAcceptForAnOlderOffer_ofTheSameHostAndEpoch_changesNothing() {
        var reoffered = offer.lapsed(Fixtures.clock(0, 16))
                             .offeredTo(host("h1"), 1, Fixtures.at(16));

        assertThat(reoffered.state()).isEqualTo(Offered.offered(host("h1"), 1, 2, Fixtures.at(16)));
        assertThat(reoffered.accepted(host("h1"), 1, 1, at(0))).isEqualTo(reoffered);
        assertThat(reoffered.accepted(host("h1"), 1, 2, at(0))
                            .state()).isEqualTo(Running.running(host("h1"), 1, false, Option.some(at(0))));
    }
}
