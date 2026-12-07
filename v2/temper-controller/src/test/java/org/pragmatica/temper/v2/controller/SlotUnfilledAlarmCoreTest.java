package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// C-QUEUE-CONVOY (v2), G-S4: `slot-unfilled(<host>)` is open while an ACTIVE host's last poll is more than 30 s old and the granting rule would
/// offer it a ticket that has waited more than 30 s. Breaking input: a free slot with a waiting ticket and polls that are not joined (the host's
/// last poll at T0, the clock past it); each case that must stay quiet is the rule's own refusal (a reservation, a pin, a young ticket, an offer
/// already made, a retired host).
class SlotUnfilledAlarmCoreTest {
    private static List<String> alarms(List<Ticket> tickets, Host host, long nowAfterT0) {
        return Alarms.list(tickets, Fleet.fleet(List.of(host)), Option.none(), List.of(), clock(0, nowAfterT0))
                     .stream()
                     .map(Alarm::text)
                     .filter(text -> text.startsWith(Alarms.SLOT_UNFILLED))
                     .toList();
    }

    @Test
    void aFreeSlotAndAWaitingTicket_openTheAlarmPastThirtySeconds_notAtThirty() {
        var host = active("h1", 10, 1, 0, 10, 10);
        var queue = List.of(waiting("t00000000001", 0, 1));

        assertThat(alarms(queue, host, 31)).containsExactly("slot-unfilled(h1)");
        assertThat(alarms(queue, host, 30)).isEmpty();
    }

    @Test
    void aHostWhoseLastPollIsRecent_opensNothing_evenWithAFittingTicket() {
        var host = active("h1", 10, 1, 25, 10, 10);

        assertThat(alarms(List.of(waiting("t00000000001", 0, 1)), host, 31)).isEmpty();
    }

    @Test
    void aTicketThatHasWaitedLessThanThirtySeconds_opensNothing() {
        var host = active("h1", 10, 1, 0, 10, 10);
        var young = Ticket.waiting(submission("t00000000001", 0, 1, 20, 3600));

        assertThat(alarms(List.of(young), host, 31)).isEmpty();
    }

    @Test
    void aHeadThatReservesTheHost_isNotAFault_soTheAlarmStaysClosed() {
        var host = active("h1", 30, 1, 0, 30, 10);
        var queue = List.of(waiting("t00000000001", 5, 20), waiting("t00000000002", 0, 1));

        assertThat(alarms(queue, host, 31)).isEmpty();
    }

    @Test
    void aTicketPinnedElsewhere_opensNothing() {
        var host = active("h1", 10, 1, 0, 10, 10);
        var pinned = Ticket.waiting(submission("t00000000001", spec(1, false), 0, 1, 0, 3600, Option.some(host("h2"))));

        assertThat(alarms(List.of(pinned), host, 31)).isEmpty();
    }

    @Test
    void aTicketAlreadyOfferedToTheHost_closesTheAlarm() {
        var host = active("h1", 10, 1, 0, 10, 10);

        assertThat(alarms(List.of(offered("t00000000001", "h1", 1, 1, 29)), host, 31)).isEmpty();
    }

    @Test
    void aRetiredHost_opensNothing() {
        var host = inState(active("h1", 10, 1, 0, 10, 10), HostState.RETIRED);

        assertThat(alarms(List.of(waiting("t00000000001", 0, 1)), host, 31)).isEmpty();
    }

    @Test
    void aFullHost_opensNothing_whateverWaits() {
        var host = active("h1", 10, 1, 0, 10, 0);

        assertThat(alarms(List.of(waiting("t00000000001", 0, 1)), host, 31)).isEmpty();
    }
}
