package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Offered;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// C-QUEUE-CONVOY (v2), G-S4, C-V277-R1 item 2: `slot-unfilled(h)` measures from ELIGIBILITY, not from creation. It fires only when a host had a free
/// slot WHILE a ticket it would be offered had been eligible for more than the bound. A ticket's eligibility starts at its enqueue, at its requeue
/// (an offer refused or lapsed) and when a reservation that held the host lifts. Breaking inputs: a ticket requeued 1 s ago, and a reservation lifted
/// 1 s ago, each with a host free since 0 and a ticket submitted at 0 (the creation clock reads 61 s and flashes the alarm for the poll interval).
class SlotUnfilledEligibilityCoreTest {
    private static Host active(String name, long h, long free, long releasedAfterT0, long lastPollAfterT0) {
        return Host.host(host(name),
                         HostState.ACTIVE,
                         h,
                         Option.some(1L),
                         Option.some(at(lastPollAfterT0)),
                         Option.none(),
                         Option.some(Report.report(h, free, List.of(), List.of(), Option.none(), at(releasedAfterT0), "v1")));
    }

    /// h1 as its polls stored it: the reservation held it up to its poll at `reservedAfterT0`.
    private static Host reservedUpTo(long reservedAfterT0) {
        return active("h1", 30, 10, 0, 60).reserved(id("t00000000001"), at(reservedAfterT0));
    }

    private static List<String> alarms(List<Ticket> tickets, List<Host> hosts, long nowAfterT0) {
        return Alarms.list(tickets, Fleet.fleet(hosts), Option.none(), List.of(), clock(0, nowAfterT0))
                     .stream()
                     .map(Alarm::text)
                     .filter(text -> text.startsWith(Alarms.SLOT_UNFILLED))
                     .toList();
    }

    /// T submitted at 0, offered to h2 at 58, refused by h2 at `refusedAt` (back to `WAITING`). h1 is free since 0.
    private static List<Ticket> refusedAt(long refusedAt) {
        return List.of(offered("t00000000001", "h2", 1, 1, 58).refusedBy(host("h2"), 1, "agent-failed", "v1", at(refusedAt)));
    }

    private static List<Host> twoHosts() {
        return List.of(active("h1", 10, 10, 0, 60), active("h2", 10, 0, 0, 60));
    }

    @Test
    void aTicketRequeuedOneSecondAgo_opensNoSlotUnfilled() {
        assertThat(alarms(refusedAt(60), twoHosts(), 61)).as("eligible for h1 for 1 s only").isEmpty();
    }

    @Test
    void aTicketEligibleForTheBoundPlusOneSecond_withAFreeSlot_opensSlotUnfilled() {
        assertThat(alarms(refusedAt(60), twoHosts(), 91)).as("requeued at 60, read at 91").containsExactly("slot-unfilled(h1)");
        assertThat(alarms(refusedAt(60), twoHosts(), 90)).as("exactly the bound").isEmpty();
    }

    @Test
    void aTicketEligibleForLongerThanTheBound_withNoFreeSlot_opensNothing() {
        var full = List.of(active("h1", 10, 0, 0, 60), active("h2", 10, 0, 0, 60));

        assertThat(alarms(refusedAt(60), full, 200)).isEmpty();
    }

    /// Not a requeue: a head R (priority 5, budget 20) wider than h1's free reserves h1; T (budget 1, submitted 0) waits behind it, ineligible. h1
    /// polls every second and its poll at `lastReservedAt` still found the reservation; at 60 R is offered to h3: the reservation lifts.
    private static Ticket head(boolean offeredToH3) {
        var submission = submission("t00000000001", 5, 20, 0, 3600);

        return offeredToH3
               ? Ticket.ticket(submission, 1, Offered.offered(host("h3"), 1, 1, at(60)))
               : Ticket.waiting(submission);
    }

    private static List<Ticket> behindHead(boolean offeredToH3) {
        return List.of(head(offeredToH3), Ticket.waiting(submission("t00000000002", 0, 1, 0, 3600)));
    }

    private static List<Host> reservedFleet() {
        return List.of(reservedUpTo(59), active("h3", 30, 0, 60, 60));
    }

    /// h1's poll at 60 no longer finds R waiting and ends the reservation.
    private static List<Host> liftedFleet() {
        return List.of(reservedUpTo(59).unreserved(at(60)), active("h3", 30, 20, 60, 60));
    }

    @Test
    void aReservationLiftedOneSecondAgo_opensNoSlotUnfilled() {
        assertThat(alarms(behindHead(false), reservedFleet(), 59)).as("control: reserved, closed").isEmpty();
        assertThat(alarms(behindHead(true), liftedFleet(), 61)).as("T eligible for h1 for 1 s only").isEmpty();
    }

    @Test
    void aReservationLiftedForTheBoundPlusOneSecond_opensSlotUnfilled() {
        assertThat(alarms(behindHead(true), liftedFleet(), 91)).as("h3 too: free since 60, T eligible since 0").containsExactlyInAnyOrder("slot-unfilled(h1)", "slot-unfilled(h3)");
        assertThat(alarms(behindHead(true), liftedFleet(), 90)).as("exactly the bound").isEmpty();
    }

    /// C-V277-R2: the alarm may be late by up to one poll period, never early. h1's last reserved poll was at 40, the poll that observes the lift is at 50:
    /// the tickets behind it are eligible from 50, so the alarm is closed through 80 (opening at 71, 40 + bound, would be early) and open from 81; h3 (free since 60) is not yet due.
    @Test
    void aLiftObservedByAPollAt50_opensSlotUnfilledNoEarlierThanTheBoundAfterThatPoll() {
        var observed = reservedUpTo(40).unreserved(at(50));

        assertThat(alarms(behindHead(true), List.of(observed, active("h3", 30, 20, 60, 60)), 75)).as("40 + 30 s passed, 50 + 30 s not").isEmpty();
        assertThat(alarms(behindHead(true), List.of(observed, active("h3", 30, 20, 60, 60)), 80)).as("exactly the bound after 50").isEmpty();
        assertThat(alarms(behindHead(true), List.of(observed, active("h3", 30, 20, 60, 60)), 81)).as("the bound after 50 passed").containsExactly("slot-unfilled(h1)");
    }
}
