package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// temper#604: two jobs that run the integration tests of one module with fixed ports never share a host.
/// Breaking inputs: two in one poll, one running, one offered, the other ways to select the module, a neighbour that only compiles it, a job behind the passed-over one,
/// a small one behind the reservation of a wide one, and a stream of them.
class FixedPortsCoreTest {
    private static final String FORGE = "-f aether/forge/forge-tests/pom.xml -Pwith-e2e verify";
    private static final String NODE = "-pl aether/node -am verify";

    private static Spec build(String repo, String args) {
        return build(repo, args, 600);
    }

    private static Spec build(String repo, String args, int runSeconds) {
        return Spec.parse(RawSpec.rawSpec(repo, SHA, "build", List.of(args.split(" ")), List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host",
                                          Option.some(runSeconds)),
                          64 * GIB)
                   .unwrap();
    }

    private static Ticket row(String id, String args, long budget, int priority, TicketState state) {
        return Ticket.ticket(submission(id, build("pragmaticalabs/pragmatica", args), priority, budget, 0, 86_400, Option.none()), 1, state);
    }

    private static Ticket queued(String id, String args) {
        return row(id, args, 10, 0, Waiting.waiting());
    }

    private static Ticket job(String host, String args) {
        return row("job000000001", args, 10, 0, Running.running(host(host), 1, false, Option.some(at(0))));
    }

    private static Admission walk(long free, Ticket... rows) {
        return Admission.offers(List.of(rows), Fleet.fleet(List.of(active("h1", 100, 1, 0, 100, free))), host("h1"), clock(0, 10));
    }

    private static List<String> offered(long free, Ticket... rows) {
        return walk(free, rows).offers().stream().map(offer -> offer.id().text()).toList();
    }

    @Test
    void ofTwoWaitingInOnePoll_oneIsOffered_andAnotherJobBesideIt() {
        assertThat(offered(100, queued("forge0000001", FORGE), queued("forge0000002", FORGE), queued("node00000001", NODE)))
            .containsExactly("forge0000001", "node00000001");
    }

    @Test
    void besideARunningOne_theSecondWaits_andStartsWhenItIsGone() {
        assertThat(offered(90, job("h1", FORGE), queued("forge0000002", FORGE))).isEmpty();
        assertThat(offered(100, queued("forge0000002", FORGE))).containsExactly("forge0000002");
    }

    @Test
    void besideAnOpenOffer_theSecondWaits() {
        var open = row("open00000000", FORGE, 10, 0, Offered.offered(host("h1"), 1, 1, at(5)));

        assertThat(offered(100, open, queued("forge0000002", FORGE))).isEmpty();
    }

    @Test
    void thePassedOverTicket_takesNoReservation_soAJobBehindItStarts() {
        var wide = row("forge0000002", FORGE, 60, 5, Waiting.waiting());
        var walk = walk(50, job("h1", FORGE), wide, queued("node00000001", NODE));

        assertThat(walk.reservation()).isEqualTo(Option.none());
        assertThat(walk.offers()).extracting(offer -> offer.id().text()).containsExactly("node00000001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-Pwith-e2e -pl aether/forge/forge-tests -am verify", "-Pwith-e2e -pl aether/node,aether/forge/forge-tests install", "-Pwith-e2e -pl :forge-tests verify",
                            "-f ./aether/forge/forge-tests verify", "-Pwith-e2e -fae verify", "-f aether/forge/pom.xml -Pwith-e2e verify",
                            "-Pwith-e2e -pl aether/forge/forge-core -amd verify",
                            "-Pwith-e2e -f aether/pom.xml -pl forge/forge-tests verify", "-f aether/forge/pom.xml -Pwith-e2e -pl forge-tests verify",
                            "-f aether/forge/pom.xml -Pwith-e2e -pl forge-core/../forge-tests verify", "-f aether/node/pom.xml -Pwith-e2e -pl ../forge/forge-tests verify",
                            "-Pwith-e2e -pl !aether/node verify", "-Pwith-e2e -pl !aether/node,!:forge-core verify", "-f aether/pom.xml -Pwith-e2e -pl !aether/forge/forge-tests verify",
                            "-P+with-e2e verify", "-Pwith-e2e -pl +aether/forge/forge-tests verify", "-Pwith-e2e -pl ${modules} verify", "-f ${pom} -pl aether/node verify"})
    void everyWayToRunTheModule_isSeen(String args) {
        assertThat(offered(90, job("h1", FORGE), queued("other0000001", args))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"-Pwith-e2e -pl aether/forge/forge-tests -am test-compile", "-Pwith-e2e -pl aether/forge/forge-tests -am test", "-pl aether/forge/forge-core -am verify", "verify",
                            "-Pwith-e2e -pl aether/node -am verify", "-f aether/node/pom.xml -Pwith-e2e verify",
                            "-Pwith-e2e -pl !aether/forge/forge-tests verify", "-Pwith-e2e -pl !:forge-tests verify", "-f aether/pom.xml -Pwith-e2e -pl !forge/forge-tests verify",
                            "-f aether/pom.xml -Pwith-e2e -pl node verify", "-pl !aether/node verify", "-Pwith-e2e -pl aether/forge/forge-core,!aether/node verify"})
    void aJobThatDoesNotRunItsTests_startsBesideOne(String args) {
        assertThat(offered(90, job("h1", FORGE), queued("other0000001", args))).containsExactly("other0000001");
    }

    @Test
    void theSamePathInAnotherRepository_isNoClash() {
        var other = Ticket.ticket(submission("other0000001", build("pragmaticalabs/temper", FORGE), 0, 10, 0, 86_400, Option.none()), 1, Waiting.waiting());

        assertThat(offered(90, job("h1", FORGE), other)).containsExactly("other0000001");
    }

    @Test
    void withTwoHosts_bothRun_andOnePinnedToTheHostOfTheOther_waits() {
        var fleet = Fleet.fleet(List.of(active("h1", 100, 1, 0, 100, 90), active("h2", 100, 1, 0, 100, 100)));
        var pinned = Ticket.ticket(submission("pinned000001", build("pragmaticalabs/pragmatica", FORGE), 5, 10, 0, 86_400, Option.some(host("h1"))), 1, Waiting.waiting());
        var free = queued("forge0000002", FORGE);

        assertThat(Admission.offers(List.of(job("h1", FORGE), pinned, free), fleet, host("h1"), clock(0, 10)).offers()).isEmpty();
        assertThat(Admission.offers(List.of(pinned, free), fleet, host("h2"), clock(0, 10)).offers()).extracting(offer -> offer.id().text())
                                                                                                     .containsExactly("forge0000002");
    }

    private static Fleet twoHosts(long free1, long free2) {
        return Fleet.fleet(List.of(active("h1", 100, 1, 0, 100, free1), active("h2", 100, 1, 0, 100, free2)));
    }

    /// The poll of h1.
    private static Admission walkOfTwo(long free1, long free2, Ticket... rows) {
        return Admission.offers(List.of(rows), twoHosts(free1, free2), host("h1"), clock(0, 10));
    }

    private static List<String> offeredIds(Admission walk) {
        return walk.offers().stream().map(offer -> offer.id().text()).toList();
    }

    private static Option<String> reserved(Admission walk) {
        return walk.reservation().map(reservation -> reservation.head().text() + "@" + reservation.host().text());
    }

    private static Ticket wide() {
        return row("wide00000000", FORGE, 60, 5, Waiting.waiting());
    }

    private static Ticket reBookedFrom(String host, Ticket row) {
        var asked = row.submission();
        var link = RebookLink.rebookLink(id("original0001"), Option.some(host(host)), false, false);

        return Ticket.waiting(Submission.submission(asked.id(), asked.spec(), asked.priority(), asked.submittedAt(), asked.deadline(), asked.budget(), asked.pin(),
                                                    asked.source(), asked.dedupKey(), Option.some(link)));
    }

    /// Two hosts, polled by h1. The host with the most free memory gets the reservation; one whose job holds the ports does not: its own poll passes the wide one over and
    /// drains nothing for it, so the small one would start on h1 and hold the wide one back.
    @Test
    void theReservation_isNotOnAHostWhoseJobHoldsThePorts() {
        var withoutPorts = walkOfTwo(40, 50, job("h2", NODE), wide(), queued("small0000001", FORGE));
        var withPorts = walkOfTwo(40, 50, job("h2", FORGE), wide(), queued("small0000001", FORGE));

        assertThat(reserved(withoutPorts)).isEqualTo(Option.some("wide00000000@h2"));
        assertThat(offeredIds(withoutPorts)).containsExactly("small0000001");
        assertThat(reserved(withPorts)).isEqualTo(Option.some("wide00000000@h1"));
        assertThat(offeredIds(withPorts)).isEmpty();
    }

    /// h2 has the memory for the wide one now, but not the ports: it is not the host that will take it.
    @Test
    void aHostWithTheMemory_whoseJobHoldsThePorts_isNotWhereTheWideOneGoes() {
        var withoutPorts = walkOfTwo(40, 90, job("h2", NODE), wide(), queued("small0000001", FORGE));
        var withPorts = walkOfTwo(40, 90, job("h2", FORGE), wide(), queued("small0000001", FORGE));

        assertThat(reserved(withoutPorts)).isEqualTo(Option.none());
        assertThat(offeredIds(withoutPorts)).containsExactly("small0000001");
        assertThat(reserved(withPorts)).isEqualTo(Option.some("wide00000000@h1"));
        assertThat(offeredIds(withPorts)).isEmpty();
    }

    @Test
    void anOpenOfferOnTheOtherHost_holdsThePortsThereToo() {
        var open = row("open00000000", FORGE, 10, 0, Offered.offered(host("h2"), 1, 1, at(5)));

        assertThat(reserved(walkOfTwo(40, 100, open, wide()))).isEqualTo(Option.some("wide00000000@h1"));
    }

    @Test
    void whenThePortsAreTakenHere_theWideOneReservesTheOtherHost() {
        var walk = walkOfTwo(90, 40, job("h1", FORGE), wide());

        assertThat(offeredIds(walk)).isEmpty();
        assertThat(reserved(walk)).isEqualTo(Option.some("wide00000000@h2"));
    }

    @Test
    void whenThePortsAreOfferedHereInThisPoll_theWideOneReservesTheOtherHost() {
        var walk = walkOfTwo(100, 40, row("first0000001", FORGE, 10, 9, Waiting.waiting()), wide());

        assertThat(offeredIds(walk)).containsExactly("first0000001");
        assertThat(reserved(walk)).isEqualTo(Option.some("wide00000000@h2"));
    }

    /// A re-book prefers any host but the one it ran on, while another could take it: one whose job holds the ports cannot.
    @Test
    void aReBook_goesBackToItsHost_whenThePortsAreTakenOnTheOther() {
        var again = reBookedFrom("h1", queued("again0000001", FORGE));

        assertThat(offeredIds(walkOfTwo(100, 90, job("h2", NODE), again))).isEmpty();
        assertThat(offeredIds(walkOfTwo(100, 90, job("h2", FORGE), again))).containsExactly("again0000001");
    }

    /// Only the ports of the other host's jobs count, not their places (temper#538): the repeat waits for a place there and does not go back to the host it avoids.
    @Test
    void aReBook_waitsForTheOtherHost_whoseJobsTakeAllItsPlaces() {
        var rows = new ArrayList<Ticket>();
        IntStream.range(0, 5).forEach(i -> rows.add(row("job00000000" + i, NODE, 1, 0, Running.running(host("h2"), 1, false, Option.some(at(0))))));
        rows.add(reBookedFrom("h1", queued("again0000001", NODE)));

        assertThat(offeredIds(walkOfTwo(100, 90, rows.toArray(Ticket[]::new)))).isEmpty();
    }

    @Test
    void aReBook_reservesItsHost_whenThePortsAreOfferedOnTheOtherInThisPoll() {
        var walk = walkOfTwo(100, 40, row("first0000001", FORGE, 10, 9, Waiting.waiting()), reBookedFrom("h2", wide()));

        assertThat(reserved(walk)).isEqualTo(Option.some("wide00000000@h2"));
    }

    private static List<String> slotUnfilled(Ticket... rows) {
        return Alarms.list(List.of(rows), Fleet.fleet(List.of(active("h1", 100, 1, 39, 100, 40), active("h2", 100, 1, 39, 100, 50))), Option.none(), List.of(), clock(0, 40))
                     .stream()
                     .map(Alarm::text)
                     .filter(text -> text.startsWith(Alarms.SLOT_UNFILLED))
                     .toList();
    }

    @Test
    void aSlotKeptForTheWideOne_isNoUnfilledSlot() {
        assertThat(slotUnfilled(job("h2", NODE), wide(), queued("small0000001", FORGE))).contains("slot-unfilled(h1)");
        assertThat(slotUnfilled(job("h2", FORGE), wide(), queued("small0000001", FORGE))).isEmpty();
    }

    private static Answered pollWith(Ticket elsewhere, long now) {
        return (Answered) PollRound.round(active("h1", 100, 1, 0, 100, 40), emptyPoll(1, 100, 40), List.of(wide(), queued("small0000001", FORGE)), twoHosts(40, 50),
                                          clock(0, now), 0, List.of(elsewhere));
    }

    @Test
    void aPoll_readsThePortsOfTheOtherHostsJobs() {
        assertThat(offeredIds(pollWith(job("h2", NODE), 10).admission())).containsExactly("small0000001");
        assertThat(offeredIds(pollWith(job("h2", FORGE), 10).admission())).isEmpty();
    }

    /// The poll holds no lock on that row: a job of a silent host past its bound is sealed by a transaction that has it, not here.
    @Test
    void aPoll_neverChangesTheRowOfAnotherHostsJob() {
        var overdue = job("h2", FORGE);

        assertThat(overdue.overdue(clock(0, 80_000))).isTrue();
        assertThat(pollWith(overdue, 80_000).changed()).extracting(row -> row.id().text()).doesNotContain("job000000001");
        assertThat(pollWith(overdue, 80_000).admission().changed()).extracting(row -> row.id().text()).doesNotContain("job000000001");
    }

    /// The wide ticket holds the reservation; a small one that takes its ports would start in the memory left over, end after the wide one could start, and hold it back.
    @Test
    void behindTheReservationOfAWideOne_aSmallOneWaits_andAJobWithoutThePortsStarts() {
        var node = row("job000000001", NODE, 60, 0, Running.running(host("h1"), 1, false, Option.some(at(0))));
        var wide = row("forge0000002", FORGE, 60, 5, Waiting.waiting());

        var walk = walk(40, node, wide, queued("forge0000003", FORGE), queued("node00000001", NODE));

        assertThat(walk.reservation().map(reservation -> reservation.head().text())).isEqualTo(Option.some("forge0000002"));
        assertThat(walk.offers()).extracting(offer -> offer.id().text()).containsExactly("node00000001");
    }

    /// While a small one runs, the wide one is passed over without a reservation and the memory it waits for goes to others. So a small one that ends before the wide one
    /// could start delays it too, and a stream of them would hold it back for ever: none of them starts behind the wide one's reservation. One poll a minute; a small one
    /// runs 4 minutes and says 1, a node job runs 9 and says 60, and there is always the next one of each.
    @Test
    void aStreamOfSmallOnes_neverHoldsAWideOneBack() {
        var endsAt = new HashMap<String, Integer>();
        var running = new ArrayList<Ticket>();
        var waiting = new ArrayList<Ticket>();

        running.add(streamed("node00000000", NODE, 60, 3600, 0, Running.running(host("h1"), 1, false, Option.some(at(0)))));
        endsAt.put("node00000000", 10);
        waiting.add(streamed("wide00000000", FORGE, 60, 600, 0, Waiting.waiting()));

        for (int i = 1; i <= 40; i++) {
            waiting.add(streamed("small00000" + two(i), FORGE, 10, 60, i, Waiting.waiting()));
            waiting.add(streamed("node000000" + two(i), NODE, 60, 3600, i, Waiting.waiting()));
        }

        for (int minute = 1; minute <= 60; minute++) {
            var now = minute;
            running.removeIf(row -> endsAt.get(row.id().text()) <= now);

            for (var id : startedAt(minute, running, waiting)) {
                if (id.equals("wide00000000")) {
                    assertThat(minute).as("the wide one starts when the job before it ends").isEqualTo(10);

                    return;
                }

                var row = waiting.stream().filter(waits -> waits.id().text().equals(id)).findFirst().orElseThrow();

                waiting.remove(row);
                running.add(Ticket.ticket(row.submission(), 1, Running.running(host("h1"), 1, false, Option.some(at(60L * minute)))));
                endsAt.put(id, minute + (id.startsWith("node") ? 9 : 4));
            }
        }

        assertThat(waiting).extracting(row -> row.id().text()).as("still waiting after an hour").doesNotContain("wide00000000");
    }

    private static List<String> startedAt(int minute, List<Ticket> running, List<Ticket> waiting) {
        var free = 100 - running.stream().mapToLong(row -> row.submission().budget()).sum();
        var rows = new ArrayList<>(running);

        rows.addAll(waiting);

        return Admission.offers(rows, Fleet.fleet(List.of(active("h1", 100, 1, 60L * minute, 100, free))), host("h1"), clock(0, 60L * minute))
                        .offers()
                        .stream()
                        .map(offer -> offer.id().text())
                        .toList();
    }

    private static Ticket streamed(String id, String args, long budget, int runSeconds, int order, TicketState state) {
        return Ticket.ticket(submission(id, build("pragmaticalabs/pragmatica", args, runSeconds), 0, budget, order, 86_400, Option.none()), 1, state);
    }

    private static String two(int number) {
        return String.format("%02d", number);
    }

    private static final long TWO_HOURS = 7200;

    private static List<String> portAlarms(Fleet fleet, long now, Ticket... rows) {
        return Alarms.list(List.of(rows), fleet, Option.none(), List.of(), clock(0, now))
                     .stream()
                     .map(Alarm::text)
                     .filter(text -> text.startsWith("fixed-ports-taken"))
                     .toList();
    }

    /// `h1` and `h2`, both ACTIVE, whose last poll was at `poll`.
    private static Fleet polledAt(long poll) {
        return Fleet.fleet(List.of(active("h1", 100, 1, poll, 100, 90), active("h2", 100, 1, poll, 100, 90)));
    }

    private static Ticket on(String id, String host) {
        return row(id, FORGE, 10, 0, Running.running(host(host), 1, false, Option.some(at(0))));
    }

    private static Ticket pinnedTo(String host) {
        return Ticket.ticket(submission("forge0000002", build("pragmaticalabs/pragmatica", FORGE), 0, 10, 0, 86_400, Option.some(host(host))), 1, Waiting.waiting());
    }

    @Test
    void withThePortsTakenOnEveryHost_theWaitIsNamed_pastTwoHours() {
        var waiting = queued("forge0000002", FORGE);
        var offeredThere = row("job000000002", FORGE, 10, 0, Offered.offered(host("h2"), 1, 1, at(TWO_HOURS)));

        assertThat(portAlarms(polledAt(TWO_HOURS), TWO_HOURS, waiting, on("job000000001", "h1"), on("job000000002", "h2"))).isEmpty();
        assertThat(portAlarms(polledAt(TWO_HOURS), TWO_HOURS + 1, waiting, on("job000000001", "h1"), on("job000000002", "h2"))).containsExactly("fixed-ports-taken(forge0000002)");
        assertThat(portAlarms(polledAt(TWO_HOURS), TWO_HOURS + 1, waiting, on("job000000001", "h1"), offeredThere)).containsExactly("fixed-ports-taken(forge0000002)");
    }

    @Test
    void withAHostWhosePortsAreFree_theWaitIsNotNamed() {
        var waiting = queued("forge0000002", FORGE);
        var fleet = polledAt(TWO_HOURS);
        var later = TWO_HOURS + 1;

        assertThat(portAlarms(fleet, later, waiting, on("job000000001", "h1"))).as("free on h2").isEmpty();
        assertThat(portAlarms(fleet, later, waiting)).as("no job at all").isEmpty();
        assertThat(portAlarms(fleet, later, queued("node00000001", NODE), on("job000000001", "h1"), on("job000000002", "h2"))).as("it needs no fixed port").isEmpty();
        assertThat(portAlarms(Fleet.fleet(List.of()), later, waiting, on("job000000001", "h1"))).as("no host at all").isEmpty();
    }

    @Test
    void onlyTheHostsThatCouldTakeTheTicket_count() {
        var later = TWO_HOURS + 1;
        var narrow = Fleet.fleet(List.of(active("h1", 100, 1, TWO_HOURS, 100, 90), active("h2", 5, 1, TWO_HOURS, 5, 5)));
        var drained = Fleet.fleet(List.of(active("h1", 100, 1, TWO_HOURS, 100, 90), inState(active("h2", 100, 1, TWO_HOURS, 100, 100), HostState.DRAINING)));
        var silent = Fleet.fleet(List.of(active("h1", 100, 1, TWO_HOURS, 100, 90), active("h2", 100, 1, 0, 100, 100)));

        assertThat(portAlarms(polledAt(TWO_HOURS), later, pinnedTo("h1"), on("job000000001", "h1"))).as("pinned").containsExactly("fixed-ports-taken(forge0000002)");
        assertThat(portAlarms(narrow, later, queued("forge0000002", FORGE), on("job000000001", "h1"))).as("too big for h2").containsExactly("fixed-ports-taken(forge0000002)");
        assertThat(portAlarms(drained, later, queued("forge0000002", FORGE), on("job000000001", "h1"))).as("h2 is closed").containsExactly("fixed-ports-taken(forge0000002)");
        assertThat(portAlarms(drained, later, pinnedTo("h2"), on("job000000001", "h2"))).as("pinned to the closed h2").containsExactly("fixed-ports-taken(forge0000002)");
        assertThat(portAlarms(silent, later, queued("forge0000002", FORGE), on("job000000001", "h1"))).as("h2 is silent").containsExactly("fixed-ports-taken(forge0000002)");
    }

    /// The host a re-book avoids is where it starts when the ports are taken on every other one, so that host's free ports end the wait.
    @Test
    void theHostARebookAvoids_counts() {
        var waiting = reBookedFrom("h2", queued("forge0000002", FORGE));

        assertThat(portAlarms(polledAt(TWO_HOURS), TWO_HOURS + 1, waiting, on("job000000001", "h1"))).isEmpty();
        assertThat(portAlarms(polledAt(TWO_HOURS), TWO_HOURS + 1, waiting, on("job000000001", "h1"), on("job000000002", "h2"))).containsExactly("fixed-ports-taken(forge0000002)");
    }
}
