package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// temper#598, temper#570: a large ticket keeps the host it waits for from poll to poll, whatever the free memory of the others does; a ticket that one host alone can take
/// holds that host only. Breaking inputs: another host with more free between two polls, a flow of raised tickets past the hour, a pinned head before an unpinned one, a small
/// ticket that has waited an hour, a head that ends in each way.
class ReservationKeptCoreTest {
    private static final int LONG = 80_000;
    private static final long HOUR = 3600;
    private static final String HEAD = "head00000000";

    /// The hosts as their polls leave them.
    private static final class Rounds {
        private final List<Host> hosts;

        Rounds(Host... hosts) {
            this.hosts = new ArrayList<>(List.of(hosts));
        }

        /// The tickets that `name` is offered when it polls with `free` of its 100 at `now`.
        List<String> poll(String name, long now, long free, Ticket... rows) {
            int index = hosts.stream().map(host -> host.name().text()).toList().indexOf(name);
            var held = Stream.of(rows)
                             .filter(row -> row.state() instanceof Running running && running.host().text().equals(name))
                             .map(Ticket::id)
                             .toList();
            var body = Fixtures.poll(1, 100, free, List.of(), held, List.of(), List.of());
            var answer = (Answered) PollRound.round(hosts.get(index), body, List.of(rows), Fleet.fleet(hosts), clock(0, now));

            hosts.set(index, answer.host());
            return answer.admission().offers().stream().map(offer -> offer.id().text()).toList();
        }

        Option<TicketId> held(String name) {
            return Option.from(hosts.stream().filter(host -> host.name().text().equals(name)).findFirst()).flatMap(Host::report).flatMap(Report::hold);
        }
    }

    private static Host full(String name) {
        return fullAt(name, 0);
    }

    private static Host fullAt(String name, long lastPoll) {
        return active(name, 100, 1, lastPoll, 100, 0);
    }

    private static Ticket row(String id, long budget, int deadline, int priority, long submitted, Option<String> pin, TicketState state) {
        return Ticket.ticket(submission(id, spec(1, false, Option.some(deadline)), priority, budget, submitted, 86_400, pin.map(Fixtures::host)), 1, state);
    }

    private static Ticket queued(String id, long budget, int priority, long submitted) {
        return row(id, budget, LONG, priority, submitted, Option.none(), Waiting.waiting());
    }

    private static Ticket job(String id, String host, long budget, int deadline) {
        return row(id, budget, deadline, 0, 0, Option.none(), Running.running(host(host), 1, false, Option.some(at(0))));
    }

    @Test
    void theReservation_staysOnItsHost_whenAnotherHostHasMoreFreeAtTheNextPoll() {
        var rounds = new Rounds(full("h1"), full("h2"));
        var head = queued(HEAD, 90, 5, 0);
        var small = queued("small0000000", 10, 0, 1);

        assertThat(rounds.poll("h1", 10, 40, head, small)).as("h1 is reserved").isEmpty();
        assertThat(rounds.poll("h2", 11, 60, head, small)).as("h2 has more free and is not reserved").containsExactly("small0000000");
        assertThat(rounds.poll("h1", 15, 40, head, small)).as("h1 still is").isEmpty();
        assertThat(rounds.poll("h1", 20, 90, head, small)).as("and the head starts there").startsWith(HEAD);
    }

    /// The hold ends by itself with its ticket: nothing removes it but the next poll of its host, which no longer finds the ticket waiting.
    @Test
    void theReservation_endsAtTheNextPoll_whenItsTicketIsCancelled_lapsed_orStartedElsewhere() {
        var small = queued("small0000000", 10, 0, 1);
        var lapsing = Ticket.ticket(submission(HEAD, spec(1, false, Option.some(LONG)), 5, 90, 0, 12, Option.none()), 1, Waiting.waiting());
        var elsewhere = row(HEAD, 90, LONG, 5, 0, Option.none(), Offered.offered(host("h2"), 1, 2, at(14)));

        for (var after : List.of(List.of(small), List.of(lapsing, small), List.of(elsewhere, small))) {
            var rounds = new Rounds(full("h1"), full("h2"));

            assertThat(rounds.poll("h1", 10, 40, lapsing, small)).as("control: reserved").isEmpty();
            assertThat(rounds.poll("h1", 15, 40, after.toArray(Ticket[]::new))).as("rows %s", after).containsExactly("small0000000");
        }
    }

    @Test
    void aTicketThatWaitedAnHour_holdsItsHostAgainstAHigherPriority_andNotBefore() {
        var old = queued(HEAD, 90, 0, 0);
        var raised = queued("raised000000", 40, 9, 100);
        var job = job("job000000001", "h1", 50, 7000);

        assertThat(new Rounds(full("h1")).poll("h1", HOUR - 10, 50, old, raised, job)).as("before the hour").containsExactly("raised000000");
        assertThat(new Rounds(full("h1")).poll("h1", HOUR + 10, 50, old, raised, job)).as("past it: the raised job would outlive the shadow").isEmpty();
    }

    /// A raised ticket that ends before the running jobs do costs the old one nothing.
    @Test
    void aRaisedTicketThatEndsByTheShadow_isStillOffered_besideAnOldReservation() {
        var raised = row("raised000000", 40, 600, 9, 100, Option.none(), Waiting.waiting());

        assertThat(new Rounds(full("h1")).poll("h1", HOUR + 10, 50, queued(HEAD, 90, 0, 0), raised, job("job000000001", "h1", 50, 7000))).containsExactly("raised000000");
    }

    /// A new raised ticket comes with every poll; each would take the room the old one waits for.
    @Test
    void underASteadyFlowOfRaisedTickets_theOldTicketStarts_whenTheRunningJobEnds() {
        var rounds = new Rounds(full("h1"));
        var old = queued(HEAD, 90, 0, 0);
        var job = job("job000000001", "h1", 50, 4000);

        for (int poll = 1; poll <= 5; poll++) {
            assertThat(rounds.poll("h1", HOUR + poll * 5, 50, old, queued("raised%06d".formatted(poll), 40, 9, HOUR + poll), job)).as("poll %d", poll).isEmpty();
        }

        assertThat(rounds.poll("h1", HOUR + 30, 100, old, queued("raised000006", 40, 9, HOUR + 26))).as("the job has ended").containsExactly(HEAD);
    }

    /// Each old ticket has a host of its own: what waits longest is not made to share one.
    @Test
    void ofTwoOldTickets_eachHoldsAHostAgainstAHigherPriority() {
        var rounds = new Rounds(full("h1"), full("h2"));
        var rows = new Ticket[]{queued(HEAD, 90, 0, 0), queued("second000000", 90, 0, 1), queued("raised000000", 40, 9, 100), job("job000000001", "h1", 50, 7000)};

        assertThat(rounds.poll("h1", HOUR + 10, 50, rows)).as("held for the oldest").isEmpty();
        assertThat(rounds.poll("h2", HOUR + 11, 50, rows)).as("held for the second").isEmpty();
        assertThat(rounds.held("h1")).isEqualTo(Option.some(id(HEAD)));
        assertThat(rounds.held("h2")).isEqualTo(Option.some(id("second000000")));
    }

    /// Past the hour the submit time decides alone, for a small ticket as for a large one.
    @Test
    void aSmallTicketThatWaitedAnHour_startsBeforeARaisedOne_andNotBefore() {
        var rows = new Ticket[]{queued("small0000000", 30, 0, 0), queued("raised000000", 40, 9, 100)};

        assertThat(new Rounds(full("h1")).poll("h1", HOUR - 10, 50, rows)).as("before the hour").containsExactly("raised000000");
        assertThat(new Rounds(full("h1")).poll("h1", HOUR + 10, 50, rows)).as("past it").containsExactly("small0000000");
    }

    /// A hold says where a ticket waits, not that it is ahead of an older one.
    @Test
    void anOlderTicket_takesTheHostOverFromTheOneItIsHeldFor() {
        var rounds = new Rounds(full("h1").reserved(id("second000000"), at(1)));
        var rows = new Ticket[]{queued("second000000", 90, 9, 5), queued(HEAD, 90, 0, 0), job("job000000001", "h1", 50, 7000)};

        assertThat(rounds.poll("h1", HOUR + 10, 50, rows)).isEmpty();
        assertThat(rounds.held("h1")).isEqualTo(Option.some(id(HEAD)));
        assertThat(rounds.poll("h1", HOUR + 20, 100, rows[0], rows[1])).as("and starts first").containsExactly(HEAD);
    }

    /// Too large, pinned elsewhere, or a repeat that avoids it: each is older than the next one, which is offered or holds the host.
    @Test
    void anOldTicketThatTheHostCouldNotTakeWhenEmpty_isSkipped_andDoesNotEndTheWalk() {
        var tooLarge = queued(HEAD, 150, 0, 0);
        var pinned = row(HEAD, 90, LONG, 0, 0, Option.some("h2"), Waiting.waiting());
        var avoiding = avoidingH1(queued(HEAD, 90, 0, 0).submission());
        var next = queued("next00000000", 90, 0, 1);
        var small = queued("small0000000", 40, 0, 1);
        var raised = queued("raised000000", 40, 9, 100);

        for (var skipped : List.of(tooLarge, pinned, avoiding)) {
            var holding = new Rounds(full("h1"), fullAt("h2", HOUR));

            assertThat(holding.poll("h1", HOUR + 10, 50, skipped, next, raised, job("job000000001", "h1", 50, 7000))).as("%s: h1 is held", skipped).isEmpty();
            assertThat(holding.held("h1")).as("%s: for the next one", skipped).isEqualTo(Option.some(id("next00000000")));
            assertThat(new Rounds(full("h1"), fullAt("h2", HOUR)).poll("h1", HOUR + 10, 50, skipped, small, raised)).as("%s: the next one is offered", skipped).containsExactly("small0000000");
        }
    }

    private static Ticket avoidingH1(Submission base) {
        return Ticket.waiting(Submission.submission(base.id(), base.spec(), base.priority(), base.submittedAt(), base.deadline(), base.budget(), base.pin(), base.source(),
                                                    base.dedupKey(), Option.some(RebookLink.rebookLink(id("original0001"), Option.some(host("h1")), false, false))));
    }

    /// The other host takes the old ticket at its next poll, so nothing is kept for it here.
    @Test
    void anOldTicketThatFitsOnAnotherHostNow_holdsNothingHere_andStopsNoLaterOldTicket() {
        var old = queued(HEAD, 90, 0, 0);
        var next = queued("next00000000", 40, 0, 1);
        var raised = queued("raised000000", 40, 9, 100);
        var rounds = new Rounds(full("h1"), active("h2", 100, 1, HOUR, 100, 95));

        assertThat(rounds.poll("h1", HOUR + 10, 50, old, next, raised)).as("the next old one").containsExactly("next00000000");
        assertThat(rounds.held("h1")).isEqualTo(Option.none());
        assertThat(rounds.poll("h1", HOUR + 12, 50, old, raised)).as("and without it a raised one").containsExactly("raised000000");
        assertThat(rounds.poll("h2", HOUR + 14, 95, old, raised)).as("the old one starts on the other host").containsExactly(HEAD);
    }

    /// temper#570: the pinned head took the only reservation, and the small ticket the room that the next large one waits for on the other host.
    @Test
    void aPinnedHead_reservesItsOwnHost_andLeavesTheOtherHostToTheNextLargeTicket() {
        var pinned = row("pinned000000", 90, LONG, 9, 0, Option.some("h1"), Waiting.waiting());
        var large = queued("large0000000", 90, 8, 0);
        var small = queued("small0000000", 10, 0, 1);

        assertThat(new Rounds(full("h1"), full("h2")).poll("h2", 10, 50, pinned, large, small)).as("h2 is held for the large one").isEmpty();
        assertThat(new Rounds(full("h1"), full("h2")).poll("h1", 10, 50, pinned, large, small)).as("h1 for the pinned one").isEmpty();
        assertThat(new Rounds(full("h1"), full("h2")).poll("h2", 10, 50, pinned, small)).as("control: the pinned one alone holds nothing back on h2").containsExactly("small0000000");
    }
}
