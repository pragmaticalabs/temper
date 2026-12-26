package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Offered;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// AD3-AD4 (S3.md "admission offers() against each host's reported free"). Breaking input: more waiting tickets than the
/// polling host's `free`, a pin to another host, an `--exclusive` ticket on a host with a job book or an open offer. Offers go
/// in priority order (then submit time), never beyond `free` less the open offers, each with the next seq and the host's live
/// epoch.
class AdmissionOrderCoreTest {
    private final Host h1 = active("h1", 10, 3, 0, 10, 3);

    private Admission offers(List<Ticket> queue, Host polling) {
        return Admission.offers(queue, Fleet.fleet(List.of(polling)), polling.name(), clock(0, 10));
    }

    private static Ticket submitted(String id, int priority, long budget, long submittedAfterT0) {
        return Ticket.waiting(Fixtures.submission(id, priority, budget, submittedAfterT0, 3600));
    }

    @Test
    void theHigherPriorityGoesFirst_thenTheEarlierSubmit() {
        var admission = offers(List.of(submitted("late00000000", 0, 2, 9), submitted("early0000000", 0, 2, 1), submitted("high00000000", 1, 2, 5)), h1);

        assertThat(admission.offers()).extracting(offer -> offer.id().text())
                                      .containsExactly("high00000000");
        assertThat(offers(List.of(submitted("late00000000", 0, 1, 9), submitted("early0000000", 0, 1, 1)), h1).offers())
            .extracting(offer -> offer.id().text())
            .containsExactly("early0000000", "late00000000");
    }

    @Test
    void offersStopAtFree_andCarryTheLiveEpochAndTheNextSeq() {
        var admission = offers(List.of(submitted("a00000000000", 0, 2, 1), submitted("b00000000000", 0, 2, 2)), h1);

        assertThat(admission.offers()).hasSize(1);
        assertThat(admission.offers().getFirst().seq()).isEqualTo(1);
        assertThat(admission.changed().getFirst().state()).isEqualTo(Offered.offered(host("h1"), 3, 1, at(10)));
    }

    @Test
    void anOpenOffer_countsAgainstFree() {
        var open = offered("open00000000", "h1", 3, 1, 5);
        var openWithBudget = Ticket.ticket(Fixtures.submission("open00000000", 0, 3, 0, 3600), 1, open.state());
        var admission = offers(List.of(openWithBudget, submitted("a00000000000", 0, 1, 1)), h1);

        assertThat(admission.offers()).isEmpty();
    }

    @Test
    void aPinToAnotherHost_isNeverOfferedHere() {
        var pinned = Ticket.waiting(Fixtures.submission("p00000000000", spec(1, false), 0, 1, 0, 3600, Option.some(host("h2"))));

        assertThat(offers(List.of(pinned), h1).offers()).isEmpty();
    }

    @Test
    void anExclusiveTicket_needsAnEmptyBook() {
        var exclusive = Ticket.waiting(Fixtures.submission("x00000000000", spec(1, true), 0, 1, 0, 3600, Option.none()));
        var busy = h1;
        var idle = active("h1", 10, 3, 0, 10, 10);

        assertThat(offers(List.of(exclusive), busy).offers()).isEmpty();
        assertThat(offers(List.of(exclusive), idle).offers()).hasSize(1);
    }

    /// The agent would take it and give the job the 10 the host has.
    @Test
    void anExclusiveTicketLargerThanTheHost_isNotOfferedThere_howeverEmpty() {
        var exclusive = Ticket.waiting(Fixtures.submission("x00000000000", spec(1, true), 0, 11, 0, 3600, Option.none()));
        var small = active("h1", 10, 3, 0, 10, 10);
        var fitting = active("h1", 11, 3, 0, 11, 11);

        assertThat(offers(List.of(exclusive), small).offers()).isEmpty();
        assertThat(offers(List.of(exclusive), fitting).offers()).hasSize(1);
    }

    @Test
    void anExclusiveOffer_closesTheHostForTheTicketsBehindIt() {
        var exclusive = Ticket.waiting(Fixtures.submission("x00000000000", spec(1, true), 5, 1, 0, 3600, Option.none()));
        var idle = active("h1", 10, 3, 0, 10, 10);

        assertThat(offers(List.of(exclusive, submitted("a00000000000", 0, 1, 1)), idle).offers()).extracting(offer -> offer.id().text())
                                                                                      .containsExactly("x00000000000");
    }
}
