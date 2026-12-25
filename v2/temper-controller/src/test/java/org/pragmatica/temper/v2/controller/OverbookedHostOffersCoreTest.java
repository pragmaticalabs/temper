package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Admission.Reservation;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// O-1224: what the walk offers on a host whose agent reports more free than `H` less its bookings: `max(H - book, min(H * percent / 100 - book, really free))`.
/// Breaking inputs: an empty book whose free is above `H`, a job on a host whose free is `H` by chance, a job above `H` with free above it, a head that needs the
/// room the bookings above `H` do not give back, a reservation while the free figures move, a job beside an `--exclusive` one.
class OverbookedHostOffersCoreTest {
    private static final long NOW = 10;
    private static final int LONG = 80_000;
    private static final Option<Overbook> PAIR = Option.some(Overbook.overbook(150, 6).unwrap());

    /// An overbooked host of `H` 100 that holds a job; `idle` is the same host when its latest poll held none.
    private static Host paired(String name, long free) {
        return active(name, 100, 1, 0, 100, free).withOverbook(PAIR);
    }

    private static Host reporting(Host host, Report report) {
        return Host.host(host.name(), host.state(), host.hNominal(), host.epoch(), host.lastPoll(), host.tunnel(), Option.some(report)).withOverbook(host.overbook());
    }

    private static Host idle(Host host) {
        return reporting(host, host.report().unwrap().withIdleSince(Option.some(at(0))));
    }

    private static Ticket row(String id, long budget, int deadline, boolean exclusive, int priority, TicketState state) {
        return Ticket.ticket(submission(id, spec(1, exclusive, Option.some(deadline)), priority, budget, 0, 86_400, Option.none()), 1, state);
    }

    private static Ticket job(String id, long budget, int deadline) {
        return row(id, budget, deadline, false, 0, Running.running(host("h1"), 1, false, Option.some(at(0))));
    }

    private static Ticket queued(String id, long budget, int deadline, int priority) {
        return row(id, budget, deadline, false, priority, Waiting.waiting());
    }

    private static Ticket exclusive(String id) {
        return row(id, 10, 600, true, 9, Waiting.waiting());
    }

    private static Admission offers(List<Host> hosts, long withheld, Ticket... rows) {
        return Admission.offers(List.of(rows), Fleet.fleet(hosts), host("h1"), clock(0, NOW), withheld);
    }

    private static List<String> offered(List<Host> hosts, Ticket... rows) {
        return ids(offers(hosts, 0, rows));
    }

    private static List<String> ids(Admission admission) {
        return admission.offers().stream().map(offer -> offer.id().text()).toList();
    }

    private static List<Reservation> reserved(String host) {
        return List.of(Reservation.reservation(id("head00000000"), host(host)));
    }

    @Test
    void anExclusiveTicket_startsOnAnEmptyHost_whoseFreeIsAboveH() {
        assertThat(offered(List.of(idle(paired("h1", 150))), exclusive("alone0000000"))).containsExactly("alone0000000");
        assertThat(offered(List.of(idle(paired("h1", 100))), exclusive("alone0000000"))).containsExactly("alone0000000");
    }

    @Test
    void anExclusiveTicket_neverStartsBesideAJob_whateverFreeTheHostReports() {
        assertThat(offered(List.of(paired("h1", 100)), job("job000000001", 50, 600), exclusive("alone0000000"))).isEmpty();
        assertThat(offered(List.of(paired("h1", 120)), job("job000000001", 30, 600), exclusive("alone0000000"))).isEmpty();
        assertThat(offered(List.of(idle(paired("h1", 150))), Fixtures.offered("open00000000", "h1", 1, 1, NOW), exclusive("alone0000000"))).isEmpty();
    }

    /// The agent books all of `H` for an exclusive job, and `percent` of `H` leaves free above that.
    @Test
    void nothingStartsBesideAnExclusiveJob_thoughTheHostReportsFree() {
        var alone = row("alone0000000", 10, 600, true, 0, Running.running(host("h1"), 1, false, Option.some(at(0))));
        var openOffer = row("alone0000000", 10, 600, true, 0, TicketState.Offered.offered(host("h1"), 1, 1, at(NOW)));

        assertThat(offered(List.of(paired("h1", 50)), alone, queued("late00000000", 5, 60, 0))).isEmpty();
        assertThat(offered(List.of(paired("h1", 150)), openOffer, queued("late00000000", 5, 60, 0))).isEmpty();
    }

    @Test
    void aJobLargerThanH_isNeverOffered_thoughItFitsTheFree() {
        var grown = active("h1", 200, 1, 0, 100, 140).withOverbook(PAIR);

        assertThat(offered(List.of(idle(paired("h1", 150))), queued("big000000000", 101, 600, 0))).isEmpty();
        assertThat(offered(List.of(grown), queued("big000000000", 101, 600, 0))).isEmpty();
        assertThat(offered(List.of(idle(paired("h1", 150))), queued("big000000000", 100, 600, 0))).containsExactly("big000000000");
    }

    /// h2 reports free above the head and can never take it: it neither counts as the host that will, nor is it reserved though its first `H` was larger.
    @Test
    void aHostWhoseHIsBelowTheHead_isNoPlaceForIt() {
        var h1 = active("h1", 120, 1, 0, 120, 30).withOverbook(PAIR);
        var h2 = active("h2", 120, 1, 0, 100, 140).withOverbook(PAIR);

        assertThat(offers(List.of(h1, h2), 0, job("job000000001", 100, 600), queued("head00000000", 110, 600, 9)).reservations()).isEqualTo(reserved("h1"));
    }

    /// Book 140 of `H` 100, free 10. When both jobs have ended the host surely has 100, not 150: a job of 5 that outlives them leaves the head of 98 too little.
    @Test
    void aBackfillThatWouldDelayTheHead_isRefused_whenTheBookIsAboveH() {
        var rows = new Ticket[]{job("job000000001", 80, 1000), job("job000000002", 60, 5000), queued("head00000000", 98, 600, 9), queued("late00000000", 5, LONG, 0)};
        var admission = offers(List.of(paired("h1", 10)), 0, rows);

        assertThat(admission.reservations()).isEqualTo(reserved("h1"));
        assertThat(ids(admission)).isEmpty();
    }

    @Test
    void aBackfillThatLeavesTheHeadItsRoom_orEndsBeforeTheShadow_isOffered_whenTheBookIsAboveH() {
        var first = job("job000000001", 80, 1000);
        var second = job("job000000002", 60, 5000);

        assertThat(offered(List.of(paired("h1", 10)), first, second, queued("head00000000", 95, 600, 9), queued("late00000000", 5, LONG, 0)))
            .containsExactly("late00000000");
        assertThat(offered(List.of(paired("h1", 10)), first, second, queued("head00000000", 98, 600, 9), queued("late00000000", 5, 3000, 0)))
            .containsExactly("late00000000");
    }

    /// The pair was taken away while the bookings are above `H`: until the agent has read it, its free still counts the percent.
    @Test
    void aHostThatLostItsPair_withABookAboveH_stillProtectsTheHead() {
        assertThat(offered(List.of(active("h1", 100, 1, 0, 100, 10)), job("job000000001", 80, 1000), job("job000000002", 60, 5000),
                           queued("head00000000", 98, 600, 9), queued("late00000000", 5, LONG, 0))).isEmpty();
    }

    /// Memory of an offer the controller cannot read is in no row, so the shadow counts it on its own.
    @Test
    void withheldMemory_isNotRoomForTheHead() {
        var rows = new Ticket[]{job("job000000001", 80, 5000), queued("head00000000", 90, 600, 9), queued("late00000000", 5, LONG, 0)};

        assertThat(ids(offers(List.of(paired("h1", 40)), 0, rows))).containsExactly("late00000000");
        assertThat(ids(offers(List.of(paired("h1", 40)), 10, rows))).isEmpty();
    }

    @Test
    void theReservation_staysOnTheHostThatIsReserving_whileTheFreeOfAnotherIsHigher() {
        var h1 = paired("h1", 10).reserved(id("head00000000"), at(0));
        var h2 = paired("h2", 40);
        var rows = new Ticket[]{job("job000000001", 80, 5000), queued("head00000000", 90, 600, 9)};

        assertThat(offers(List.of(h1, h2), 0, rows).reservations()).isEqualTo(reserved("h1"));
        assertThat(offers(List.of(h1.unreserved(at(1)), h2), 0, rows).reservations()).isEqualTo(reserved("h2"));
    }

    /// Two hosts can both be held for the head (two polls at once, or one was silent for a while). Were free to decide, each could win its own poll for ever.
    @Test
    void ofTwoHostsHeldAtOneTime_theNameDecides_notTheFree() {
        var rows = new Ticket[]{job("job000000001", 80, 5000), queued("head00000000", 90, 600, 9)};

        for (long free : List.of(10L, 30L, 50L)) {
            assertThat(offers(List.of(paired("h2", 30).reserved(id("head00000000"), at(0)), paired("h1", free).reserved(id("head00000000"), at(0))), 0, rows).reservations()).as("free %d", free)
                                                                                                                                 .isEqualTo(reserved("h1"));
        }
    }

    @Test
    void aReservingHostWithoutAPair_keepsTheReservation_whileTheFreeOfAnotherIsHigher() {
        var h1 = active("h1", 100, 1, 0, 100, 10).reserved(id("head00000000"), at(0));

        assertThat(offers(List.of(h1, active("h2", 100, 1, 0, 100, 40)), 0, job("job000000001", 80, 5000), queued("head00000000", 90, 600, 9)).reservations())
            .isEqualTo(reserved("h1"));
    }

    @Test
    void theJobLimitOfThePair_endsTheOffers() {
        var rows = new ArrayList<Ticket>();

        for (int i = 0; i < 5; i++) {
            rows.add(job("job00000000" + i, 5, 600));
        }

        rows.add(queued("late00000001", 5, 60, 0));
        rows.add(queued("late00000002", 5, 60, 0));

        assertThat(offered(List.of(paired("h1", 90)), rows.toArray(Ticket[]::new))).containsExactly("late00000001");
    }

    /// The agent books at most three quarters of the machine's memory for an exclusive job, so a large host that is not overbooked reports free beside it.
    @Test
    void nothingStartsBesideAnExclusiveJob_onAHostThatIsNotOverbooked() {
        var large = active("h1", 100, 1, 0, 100, 25);
        var alone = row("alone0000000", 10, 600, true, 0, Running.running(host("h1"), 1, false, Option.some(at(0))));
        var openOffer = row("alone0000000", 10, 600, true, 0, TicketState.Offered.offered(host("h1"), 1, 1, at(NOW)));
        var late = queued("late00000000", 5, 60, 0);

        assertThat(offered(List.of(large), alone, late)).as("running").isEmpty();
        assertThat(offered(List.of(large), openOffer, late)).as("offered").isEmpty();
        assertThat(offered(List.of(large), job("job000000001", 75, 600), late)).as("control: beside a job that is not exclusive").containsExactly("late00000000");
    }
}
