package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// C-QUEUE-CONVOY (v2), G-S4 (lead call): `slot-unfilled(<host>)` is open while an ACTIVE host has a free slot, the granting rule would offer it a
/// ticket, and more than 30 s have passed since `max(the host's latest slot release, the submit time of the oldest ticket it would offer)`.
/// Breaking input: a host that KEEPS POLLING (its last poll is a second old at every reading) with a free slot and an eligible waiter, which the
/// polls do not join: open at 31 s, not at 29 s. A proxy by the age of the host's last poll never opens for it. Each case that must stay quiet is
/// the rule's own refusal or a young reference time.
class SlotUnfilledAlarmCoreTest {
    /// An ACTIVE host that polled one second before `nowAfterT0`, its slot released at `releasedAfterT0` and `free` of 10 free since.
    private static Host polling(long releasedAfterT0, long free, long nowAfterT0) {
        return Host.host(host("h1"),
                         HostState.ACTIVE,
                         10,
                         Option.some(1L),
                         Option.some(at(nowAfterT0 - 1)),
                         Option.none(),
                         Option.some(Report.report(10, free, List.of(), List.of(), Option.none(), at(releasedAfterT0), "v1")));
    }

    private static List<String> alarms(List<Ticket> tickets, Host host, long nowAfterT0) {
        return Alarms.list(tickets, Fleet.fleet(List.of(host)), Option.none(), List.of(), clock(0, nowAfterT0))
                     .stream()
                     .map(Alarm::text)
                     .filter(text -> text.startsWith(Alarms.SLOT_UNFILLED))
                     .toList();
    }

    private static List<String> alarmsWhilePolling(List<Ticket> tickets, long releasedAfterT0, long free, long nowAfterT0) {
        return alarms(tickets, polling(releasedAfterT0, free, nowAfterT0), nowAfterT0);
    }

    @Test
    void aHostThatKeepsPolling_withAFreeSlotAndAnEligibleWaiter_opensPastThirtySeconds_notAtTwentyNine() {
        var queue = List.of(waiting("t00000000001", 0, 1));

        assertThat(alarmsWhilePolling(queue, 0, 10, 29)).isEmpty();
        assertThat(alarmsWhilePolling(queue, 0, 10, 30)).isEmpty();
        assertThat(alarmsWhilePolling(queue, 0, 10, 31)).containsExactly("slot-unfilled(h1)");
    }

    @Test
    void aSlotReleasedRecently_countsFromTheRelease_notFromTheOldWaiter() {
        var queue = List.of(waiting("t00000000001", 0, 1));

        assertThat(alarmsWhilePolling(queue, 25, 10, 31)).isEmpty();
        assertThat(alarmsWhilePolling(queue, 25, 10, 56)).containsExactly("slot-unfilled(h1)");
    }

    @Test
    void aTicketThatHasWaitedLessThanThirtySeconds_countsFromItsSubmitTime() {
        var young = Ticket.waiting(submission("t00000000001", 0, 1, 20, 3600));

        assertThat(alarmsWhilePolling(List.of(young), 0, 10, 31)).isEmpty();
        assertThat(alarmsWhilePolling(List.of(young), 0, 10, 51)).containsExactly("slot-unfilled(h1)");
    }

    @Test
    void aHeadThatReservesTheHost_isNotAFault_soTheAlarmStaysClosed() {
        var host = Host.host(host("h1"),
                             HostState.ACTIVE,
                             30,
                             Option.some(1L),
                             Option.some(at(30)),
                             Option.none(),
                             Option.some(Report.report(30, 10, List.of(), List.of(), Option.none(), at(0), "v1")));
        var queue = List.of(waiting("t00000000001", 5, 20), waiting("t00000000002", 0, 1));

        assertThat(alarms(queue, host, 31)).isEmpty();
    }

    @Test
    void aTicketPinnedElsewhere_opensNothing() {
        var pinned = Ticket.waiting(submission("t00000000001", spec(1, false), 0, 1, 0, 3600, Option.some(host("h2"))));

        assertThat(alarmsWhilePolling(List.of(pinned), 0, 10, 31)).isEmpty();
    }

    @Test
    void aTicketAlreadyOfferedToTheHost_closesTheAlarm() {
        assertThat(alarmsWhilePolling(List.of(offered("t00000000001", "h1", 1, 1, 29)), 0, 10, 31)).isEmpty();
    }

    @Test
    void aRetiredHost_opensNothing() {
        var host = inState(polling(0, 10, 31), HostState.RETIRED);

        assertThat(alarms(List.of(waiting("t00000000001", 0, 1)), host, 31)).isEmpty();
    }

    @Test
    void aFullHost_opensNothing_whateverWaits() {
        assertThat(alarmsWhilePolling(List.of(waiting("t00000000001", 0, 1)), 0, 0, 31)).isEmpty();
    }

    @Test
    void theRelease_isTheTimeOfThePollThatShowedMoreFreeThanThePollBefore() {
        var first = Report.report(10, 4, List.of(), List.of(), Option.none(), at(5), "v1");
        var fuller = Report.report(10, 6, List.of(), List.of(), Option.some(first), at(10), "v1");
        var same = Report.report(10, 6, List.of(), List.of(), Option.some(fuller), at(15), "v1");
        var taken = Report.report(10, 3, List.of(), List.of(), Option.some(same), at(20), "v1");

        assertThat(first.releasedAt()).isEqualTo(Option.some(at(5)));
        assertThat(fuller.releasedAt()).isEqualTo(Option.some(at(10)));
        assertThat(same.releasedAt()).isEqualTo(Option.some(at(10)));
        assertThat(taken.releasedAt()).isEqualTo(Option.some(at(10)));
    }
}
