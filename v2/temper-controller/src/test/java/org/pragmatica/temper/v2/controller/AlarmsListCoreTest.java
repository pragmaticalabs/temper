package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// S3.md "AlarmsListTest" (design 9): the alarm list is a pure function of state, each alarm open while its condition holds.
/// Breaking input per alarm: a refused offer, a budget above every ACTIVE host, a silent host, an agent's local alarm, a revoked
/// held id, and `side-by-side-overdue` past 24 h with a terms host that has not moved. Each closes when its condition ends. The
/// Terra IT `AlarmsListTest` is a later lane's.
class AlarmsListCoreTest {
    private static Host withReport(Host host, Report report) {
        return Host.host(host.name(), host.state(), host.hNominal(), host.epoch(), host.lastPoll(), host.tunnel(), Option.some(report));
    }

    private static List<String> texts(List<Alarm> alarms) {
        return alarms.stream()
                     .map(Alarm::text)
                     .toList();
    }

    private static List<String> list(List<Ticket> tickets, Fleet fleet, long nowAfterT0) {
        return texts(Alarms.list(tickets, fleet, Option.none(), List.of(), clock(0, nowAfterT0)));
    }

    @Test
    void aQuietFleet_hasNoAlarms() {
        assertThat(list(List.of(waiting("t00000000001", 0, 1)), Fleet.fleet(List.of(active("h1", 10, 1, 0))), 10)).isEmpty();
    }

    @Test
    void aRefusedOffer_opensOfferRefused_untilTheNextOffer() {
        var refused = Ticket.ticket(Fixtures.submission("t00000000001", 0, 1, 0, 3600), 1, Waiting.waitingAfterRefusal("no-room", at(0)));
        var fleet = Fleet.fleet(List.of(active("h1", 10, 1, 0)));

        assertThat(list(List.of(refused), fleet, 10)).containsExactly("offer-refused(t00000000001)");
        assertThat(list(List.of(refused.offeredTo(host("h1"), 1, at(11))), fleet, 12)).isEmpty();
    }

    @Test
    void aWaitingBudgetAboveEveryActiveHost_opensBudgetExceedsFleet() {
        var fleet = Fleet.fleet(List.of(active("h1", 8, 1, 0)));

        assertThat(list(List.of(waiting("t00000000001", 0, 9)), fleet, 10)).containsExactly("budget-exceeds-fleet(t00000000001)");
        assertThat(list(List.of(waiting("t00000000001", 0, 8)), fleet, 10)).isEmpty();
    }

    @Test
    void aTicketPastItsDeadline_isExpiredFirst_soItRaisesNoAlarm() {
        var expiring = Ticket.waiting(Fixtures.submission("t00000000001", 0, 9, 0, 5));

        assertThat(list(List.of(expiring), Fleet.fleet(List.of(active("h1", 8, 1, 0))), 10)).isEmpty();
    }

    @Test
    void aSilentLiveHost_opensHostStale_aRetiredOneDoesNot() {
        var host = active("h1", 10, 1, 0);

        assertThat(list(List.of(), Fleet.fleet(List.of(host)), 61)).containsExactly("host-stale(h1)");
        assertThat(list(List.of(), Fleet.fleet(List.of(host)), 60)).isEmpty();
        assertThat(list(List.of(), Fleet.fleet(List.of(inState(host, HostState.RETIRED))), 61)).isEmpty();
    }

    @Test
    void anAgentsLocalAlarm_opensNameOfHost_whileTheLatestPollListsIt() {
        var alarmed = withReport(active("h1", 10, 1, 0), Report.report(10, 10, List.of("v1-present", "foreign-unit"), List.of()));

        assertThat(list(List.of(), Fleet.fleet(List.of(alarmed)), 10)).containsExactlyInAnyOrder("v1-present(h1)", "foreign-unit(h1)");
        assertThat(list(List.of(), Fleet.fleet(List.of(withReport(alarmed, report(10, 10)))), 10)).isEmpty();
    }

    @Test
    void aRevokedHeldId_opensRevokedHeld_whileTheLatestPollRevokedIt() {
        var revoked = withReport(active("h1", 10, 1, 0), Report.report(10, 10, List.of(), List.of(id("t00000000007"))));

        assertThat(list(List.of(), Fleet.fleet(List.of(revoked)), 10)).containsExactly("revoked-held(t00000000007)");
    }

    @Test
    void aRetiredHostsLastReport_opensNothing() {
        var retired = inState(withReport(active("h1", 10, 1, 0), Report.report(10, 10, List.of("v1-present"), List.of(id("t00000000007")))),
                              HostState.RETIRED);

        assertThat(list(List.of(), Fleet.fleet(List.of(retired)), 10)).isEmpty();
    }

    @Test
    void sideBySideOverdue_needsMoreThan24h_andAHostThatHasNotMoved() {
        var unmoved = Fleet.fleet(List.of(withReport(active("h1", 10, 1, 0), Report.report(10, 10, List.of("v1-present"), List.of()))));
        var moved = Fleet.fleet(List.of(active("h1", 10, 1, 0)));
        var neverPolled = Fleet.fleet(List.of(Host.newHost(host("h1"), 10)));
        var terms = List.of(host("h1"));
        long day = 24 * 3600;

        assertThat(texts(Alarms.list(List.of(), unmoved, Option.some(T0), terms, clock(0, day)))).doesNotContain("side-by-side-overdue");
        assertThat(texts(Alarms.list(List.of(), unmoved, Option.some(T0), terms, clock(0, day + 1)))).contains("side-by-side-overdue");
        assertThat(texts(Alarms.list(List.of(), neverPolled, Option.some(T0), terms, clock(0, day + 1)))).contains("side-by-side-overdue");
        assertThat(texts(Alarms.list(List.of(), moved, Option.some(T0), terms, clock(day, day + 1)))).doesNotContain("side-by-side-overdue");
        assertThat(texts(Alarms.list(List.of(), unmoved, Option.none(), terms, clock(0, day + 1)))).doesNotContain("side-by-side-overdue");
    }
}
