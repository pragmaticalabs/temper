package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// C-V277-R1 item 2, the writers of eligibility: the poll of a host a reservation holds stores that poll's time (`Report.reservedAt`) and a later poll
/// keeps it; a refused offer and a lapsed offer return the ticket to `WAITING` eligible from the time of the poll that returned it.
class PollStoresEligibilityCoreTest {
    private static Answered poll(Host host, List<Ticket> rows, long nowAfterT0) {
        return (Answered) PollRound.round(host, emptyPoll(1, 30, 10), rows, Fleet.fleet(List.of(host)), clock(0, nowAfterT0));
    }

    @Test
    void aPollOfAHostAReservationHolds_storesItsTime_andALaterPollKeepsIt() {
        var head = Ticket.waiting(submission("t00000000001", 5, 20, 0, 3600));
        var small = Ticket.waiting(submission("t00000000002", 0, 1, 0, 3600));
        var held = poll(active("h1", 30, 1, 0, 30, 10), List.of(head, small), 40);
        var lifted = poll(held.host(), List.of(small), 50);

        assertThat(held.host().report().flatMap(Report::reservedAt)).as("the reservation held h1 at 40").isEqualTo(Option.some(at(40)));
        assertThat(lifted.admission().offers()).as("the reservation is gone: small is offered").hasSize(1);
        assertThat(lifted.host().report().flatMap(Report::reservedAt)).as("the poll that observes the lift (50) stores its own time, not the last reserved poll's (40): the alarm is never early").isEqualTo(Option.some(at(50)));
    }

    @Test
    void anOfferThatLapses_returnsToWaitingEligibleFromThePollThatReturnedIt() {
        var lapsed = offered("t00000000001", "h1", 1, 1, 0).lapsed(clock(0, 16));

        assertThat(lapsed.eligibleSince()).isEqualTo(at(16));
    }

    @Test
    void aTicketThatNeverLeftTheQueue_isEligibleFromItsSubmitTime() {
        assertThat(Ticket.waiting(submission("t00000000001", 0, 1, 7, 3600)).eligibleSince()).isEqualTo(at(7));
    }
}
