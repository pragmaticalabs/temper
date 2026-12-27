package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 6 (IB5, S3.md), the offers and reservation reader. Breaking input: an offer or a reservation on a `STALE` host. A host
/// silent for more than `T`, a draining host (but for a ticket pinned to it) or a retired one, and one with no live epoch are offered nothing and reserved
/// nothing. The Terra IT `StaleHostGetsNoOfferTest` is a later lane's.
class StaleHostGetsNoOfferCoreTest {
    private final List<Ticket> queue = List.of(waiting("t00000000001", 0, 2));

    private Admission offersTo(Host polling, long nowAfterT0) {
        return Admission.offers(queue, Fleet.fleet(List.of(polling)), polling.name(), clock(0, nowAfterT0));
    }

    @Test
    void aLiveHost_isOfferedTheTicket() {
        assertThat(offersTo(active("h1", 10, 1, 0), 60).offers()).hasSize(1);
    }

    @Test
    void aStaleHost_isOfferedNothing() {
        var admission = offersTo(active("h1", 10, 1, 0), 61);

        assertThat(admission.offers()).isEmpty();
        assertThat(admission.changed()).isEmpty();
    }

    @Test
    void aDrainingRetiredOrNewHost_isOfferedNothing() {
        var base = active("h1", 10, 1, 0);

        assertThat(offersTo(inState(base, HostState.DRAINING), 10).offers()).isEmpty();
        assertThat(offersTo(inState(base, HostState.RETIRED), 10).offers()).isEmpty();
        assertThat(offersTo(inState(base, HostState.NEW), 10).offers()).isEmpty();
    }

    private static Ticket pinned(String id, String host) {
        return Ticket.waiting(submission(id, spec(1, false), 0, 2, 0, 3600, Option.some(host(host))));
    }

    /// How a new or repaired host is checked before it is opened (`temper builder open`): the build that names it runs there, nothing else does.
    @Test
    void aDrainingHost_isOfferedTheTicketPinnedToIt_andNoOther() {
        var h1 = inState(active("h1", 10, 1, 0), HostState.DRAINING);
        var fleet = Fleet.fleet(List.of(h1, active("h2", 10, 1, 0)));
        var tickets = List.of(waiting("any000000001", 5, 2), pinned("other0000001", "h2"), pinned("check0000001", "h1"));

        assertThat(Admission.offers(tickets, fleet, h1.name(), clock(0, 10)).offers()).extracting(Offer::id).containsExactly(id("check0000001"));
    }

    @Test
    void aRetiredNewOrStaleHost_isNotOfferedTheTicketPinnedToIt() {
        var base = active("h1", 10, 1, 0);
        var tickets = List.of(pinned("check0000001", "h1"));

        for (var state : List.of(HostState.RETIRED, HostState.NEW)) {
            assertThat(Admission.offers(tickets, Fleet.fleet(List.of(inState(base, state))), base.name(), clock(0, 10)).offers()).isEmpty();
        }
        assertThat(Admission.offers(tickets, Fleet.fleet(List.of(inState(base, HostState.DRAINING))), base.name(), clock(0, 61)).offers()).isEmpty();
    }

    @Test
    void aHeadThatFitsNowhereYet_isNotReservedOnADrainingHost() {
        var closed = inState(active("big", 20, 1, 100, 20, 5), HostState.DRAINING);
        var polling = active("small", 4, 1, 100, 4, 1);

        assertThat(Admission.offers(List.of(waiting("head00000000", 0, 10)), Fleet.fleet(List.of(closed, polling)), polling.name(), clock(0, 120)).reservation()).isEqualTo(Option.none());
    }

    @Test
    void aStaleHost_isNeverReserved_forAHeadThatFitsOnlyThere() {
        var staleBig = active("big", 20, 1, 0, 20, 20);
        var polling = active("small", 4, 1, 100, 4, 1);
        var admission = Admission.offers(List.of(waiting("head00000000", 0, 10)), Fleet.fleet(List.of(staleBig, polling)), polling.name(), clock(0, 120));

        assertThat(admission.reservation()).isEqualTo(Option.none());
        assertThat(admission.offers()).isEmpty();
    }

    @Test
    void aLiveBigHost_isReserved_whenTheHeadFitsNowhereYet() {
        var liveBig = active("big", 20, 1, 100, 20, 5);
        var polling = active("small", 4, 1, 100, 4, 1);
        var admission = Admission.offers(List.of(waiting("head00000000", 0, 10)), Fleet.fleet(List.of(liveBig, polling)), polling.name(), clock(0, 120));

        assertThat(admission.reservation()).isEqualTo(Option.some(Admission.Reservation.reservation(id("head00000000"), host("big"))));
    }
}
