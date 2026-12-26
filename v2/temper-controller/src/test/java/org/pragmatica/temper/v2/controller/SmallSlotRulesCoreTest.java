package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Submission.Forecast;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// temper#624: one extra slot for a small job. Memory in GiB; the polling host h1 has `H` = 40 GiB and its report is what each test says.
class SmallSlotRulesCoreTest {
    private static final long NOW = 1000;
    private static final long TEN_MINUTES = 600;

    private static Host slotHost(String name, long h, long free, Option<Long> slotFree, boolean on) {
        return Host.host(host(name),
                         HostState.ACTIVE,
                         h,
                         Option.some(1L),
                         Option.some(at(NOW)),
                         Option.none(),
                         Option.some(report(h, free).withSlotFree(slotFree)))
                   .withSmallSlot(on);
    }

    private static Host h1(long free) {
        return slotHost("h1", 40 * GIB, free, Option.some(6 * GIB), true);
    }

    private static Spec kindSpec(String kind, boolean exclusive, long runSeconds) {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper",
                                          SHA,
                                          kind,
                                          kind.equals("script")
                                          ? List.of("ops/check.sh")
                                          : List.of("verify"),
                                          List.of(),
                                          List.of(),
                                          Option.some(1),
                                          1,
                                          false,
                                          List.of(),
                                          exclusive,
                                          "host",
                                          Option.some((int) runSeconds)),
                          64 * GIB)
                   .unwrap();
    }

    private static Submission job(String id, Spec spec, int priority, long budget) {
        return submission(id, spec, priority, budget, 0, 100_000, Option.none());
    }

    private static Submission forecasted(Submission submission, long peak, boolean small) {
        return submission.withForecast(Option.some(Forecast.forecast(peak, small)));
    }

    /// A waiting ticket expected to be short, with a peak equal to its budget.
    private static Ticket small(String id, long budget) {
        return small(id, budget, budget, 100);
    }

    private static Ticket small(String id, long budget, long peak, long runSeconds) {
        return Ticket.waiting(forecasted(job(id, kindSpec("build", false, runSeconds), 0, budget), peak, true));
    }

    private static Ticket ordinary(String id, int priority, long budget, long runSeconds) {
        return Ticket.waiting(job(id, kindSpec("build", false, runSeconds), priority, budget));
    }

    private static Ticket runningJob(String id, long budget, long peak, long since, long runSeconds, boolean slot, boolean exclusive) {
        var submission = forecasted(job(id, kindSpec("build", exclusive, runSeconds), 0, budget), peak, false);

        return Ticket.ticket(submission, 1, Running.running(host("h1"), 1, false, Option.some(at(since)), slot));
    }

    private static Ticket filler(long budget, long peak) {
        return runningJob("filler000000", budget, peak, NOW, 10_000, false, false);
    }

    private static Ticket slotRunning(long budget, long since) {
        return runningJob("slotrun00000", budget, budget, since, 100, true, false);
    }

    private static Admission offers(Host polling, List<Host> others, Ticket... tickets) {
        var hosts = new ArrayList<>(List.of(polling));
        hosts.addAll(others);

        return Admission.offers(List.of(tickets), Fleet.fleet(hosts), polling.name(), clock(NOW, NOW));
    }

    private static Admission offers(Host polling, Ticket... tickets) {
        return offers(polling, List.of(), tickets);
    }

    private static List<String> slotIds(Admission admission) {
        return admission.offers()
                        .stream()
                        .filter(offer -> offer.slot().equals(Option.some(true)))
                        .map(offer -> offer.id().text())
                        .toList();
    }

    private static List<String> normalIds(Admission admission) {
        return admission.offers()
                        .stream()
                        .filter(offer -> offer.slot().isEmpty())
                        .map(offer -> offer.id().text())
                        .toList();
    }

    private static List<String> held(Admission admission) {
        return admission.heldBySlot().stream().map(TicketId::text).toList();
    }

    @Test
    void aSmallJobThatFitsNoFreeMemory_takesTheSlot_andLeavesNoReservation() {
        var admission = offers(h1(0), filler(20 * GIB, 10 * GIB), small("small0000000", 6 * GIB));

        assertThat(slotIds(admission)).containsExactly("small0000000");
        assertThat(normalIds(admission)).isEmpty();
        assertThat(admission.reservation()).isEqualTo(Option.none());
        assertThat(admission.changed()).singleElement()
                                       .satisfies(row -> assertThat(row.state()).isEqualTo(Offered.offered(host("h1"), 1, 1, at(NOW), true)));
    }

    @Test
    void theSwitchOff_givesNoSlot() {
        var off = slotHost("h1", 40 * GIB, 0, Option.some(6 * GIB), false);

        assertThat(slotIds(offers(off, filler(20 * GIB, 10 * GIB), small("small0000000", GIB)))).isEmpty();
    }

    @Test
    void theSlot_takesAtMostSixGib() {
        var roomy = slotHost("h1", 40 * GIB, 0, Option.some(8 * GIB), true);

        assertThat(slotIds(offers(roomy, filler(20 * GIB, 10 * GIB), small("small0000000", 6 * GIB)))).hasSize(1);
        assertThat(slotIds(offers(roomy, filler(20 * GIB, 10 * GIB), small("small0000000", 6 * GIB + 1)))).isEmpty();
    }

    @Test
    void execAndScript_neverTakeTheSlot() {
        for (var kind : List.of("exec", "script")) {
            var ticket = Ticket.waiting(forecasted(job("small0000000", kindSpec(kind, false, 100), 0, GIB), GIB, true));
            var named = h1(0).report()
                             .map(last -> last.withKinds(Option.some(List.of("exec", "script"))));
            var polling = Host.host(host("h1"), HostState.ACTIVE, 40 * GIB, Option.some(1L), Option.some(at(NOW)), Option.none(), named)
                              .withSmallSlot(true);

            assertThat(slotIds(offers(polling, filler(20 * GIB, 10 * GIB), ticket))).as(kind).isEmpty();
        }
    }

    @Test
    void anExclusiveJob_neverTakesTheSlot() {
        var ticket = Ticket.waiting(forecasted(job("small0000000", kindSpec("build", true, 100), 0, GIB), GIB, true));

        assertThat(slotIds(offers(h1(40 * GIB), filler(20 * GIB, 10 * GIB), ticket))).isEmpty();
    }

    @Test
    void aJobNotForecastShort_neverTakesTheSlot() {
        var unknown = ordinary("small0000000", 0, GIB, 100);
        var longJob = Ticket.waiting(forecasted(job("small0000000", kindSpec("build", false, 100), 0, GIB), GIB, false));

        assertThat(slotIds(offers(h1(0), filler(20 * GIB, 10 * GIB), unknown))).isEmpty();
        assertThat(slotIds(offers(h1(0), filler(20 * GIB, 10 * GIB), longJob))).isEmpty();
    }

    @Test
    void aHostThatIsNotOpenToTheTicket_givesNoSlot() {
        var elsewhere = slotHost("h2", 40 * GIB, 0, Option.none(), false);
        var pinned = Ticket.waiting(forecasted(submission("small0000000",
                                                          kindSpec("build", false, 100),
                                                          0,
                                                          GIB,
                                                          0,
                                                          100_000,
                                                          Option.some(host("h2"))),
                                               GIB,
                                               true));

        assertThat(slotIds(offers(h1(0), List.of(elsewhere), filler(20 * GIB, 10 * GIB), pinned))).isEmpty();
    }

    @Test
    void aSoftlyAvoidedHost_givesNoSlot() {
        var other = slotHost("h2", 40 * GIB, 0, Option.none(), false);
        var rebooked = Ticket.waiting(Submission.submission(id("small0000000"),
                                                            kindSpec("build", false, 100),
                                                            0,
                                                            at(0),
                                                            at(100_000),
                                                            GIB,
                                                            Option.none(),
                                                            "source-sha256",
                                                            Option.none(),
                                                            Option.some(RebookLink.rebookLink(id("earlier00000"),
                                                                                              Option.some(host("h1")),
                                                                                              false,
                                                                                              false)))
                                                .withForecast(Option.some(Forecast.forecast(GIB, true))));

        assertThat(slotIds(offers(h1(0), List.of(other), filler(20 * GIB, 10 * GIB), rebooked))).isEmpty();
        assertThat(slotIds(offers(h1(0), filler(20 * GIB, 10 * GIB), rebooked))).hasSize(1);
    }

    @Test
    void anotherHostThatTakesItNow_keepsItOutOfTheSlot() {
        var other = slotHost("h2", 40 * GIB, 8 * GIB, Option.none(), false);

        assertThat(slotIds(offers(h1(0), List.of(other), filler(20 * GIB, 10 * GIB), small("small0000000", GIB)))).isEmpty();
    }

    @Test
    void anExclusiveJobOnTheHost_givesNoSlot() {
        var alone = runningJob("filler000000", 20 * GIB, GIB, NOW, 10_000, false, true);

        assertThat(slotIds(offers(h1(0), alone, small("small0000000", GIB)))).isEmpty();
    }

    @Test
    void anOpenSlotOffer_givesNoSecondSlot() {
        var open = Ticket.ticket(job("slotoff00000", kindSpec("build", false, 100), 0, GIB), 1, Offered.offered(host("h1"), 1, 1, at(NOW), true));

        assertThat(slotIds(offers(h1(0), filler(20 * GIB, 10 * GIB), open, small("small0000000", GIB)))).isEmpty();
    }

    @Test
    void aSlotJobYoungerThanTenMinutes_givesNoSecondSlot_butAtTenMinutesItDoes() {
        var young = slotRunning(GIB, NOW - TEN_MINUTES + 1);
        var old = slotRunning(GIB, NOW - TEN_MINUTES);

        assertThat(slotIds(offers(h1(0), filler(20 * GIB, 10 * GIB), young, small("small0000000", GIB)))).isEmpty();
        assertThat(slotIds(offers(h1(0), filler(20 * GIB, 10 * GIB), old, small("small0000000", GIB)))).containsExactly("small0000000");
    }

    @Test
    void oneWalk_offersTheSlotOnce() {
        var admission = offers(h1(0), filler(20 * GIB, 10 * GIB), small("small0000000", GIB), small("small1000000", GIB));

        assertThat(slotIds(admission)).containsExactly("small0000000");
    }

    @Test
    void theReportedRoomMustHoldTheBudget() {
        var none = slotHost("h1", 40 * GIB, 0, Option.none(), true);
        var short1 = slotHost("h1", 40 * GIB, 0, Option.some(2 * GIB - 1), true);
        var exact = slotHost("h1", 40 * GIB, 0, Option.some(2 * GIB), true);

        assertThat(slotIds(offers(none, filler(20 * GIB, 10 * GIB), small("small0000000", 2 * GIB)))).isEmpty();
        assertThat(slotIds(offers(short1, filler(20 * GIB, 10 * GIB), small("small0000000", 2 * GIB)))).isEmpty();
        assertThat(slotIds(offers(exact, filler(20 * GIB, 10 * GIB), small("small0000000", 2 * GIB)))).hasSize(1);
    }

    /// The ticket counts with its budget, not with its forecast peak.
    @Test
    void thePeaksWithTheTicketsBudget_mayReachHButNotPassIt() {
        assertThat(slotIds(offers(h1(0), filler(40 * GIB, 36 * GIB), small("small0000000", 4 * GIB, GIB, 100)))).hasSize(1);
        assertThat(slotIds(offers(h1(0), filler(40 * GIB, 36 * GIB + 1), small("small0000000", 4 * GIB, GIB, 100)))).isEmpty();
    }

    @Test
    void aPeakNeverExceedsTheBudget() {
        assertThat(slotIds(offers(h1(0), filler(36 * GIB, 90 * GIB), small("small0000000", 4 * GIB)))).hasSize(1);
    }

    @Test
    void memoryTheControllerCannotShow_givesNoSlot() {
        var queue = List.of(filler(20 * GIB, 10 * GIB), small("small0000000", GIB));

        assertThat(slotIds(Admission.offers(queue, Fleet.fleet(List.of(h1(0))), host("h1"), clock(NOW, NOW), 1))).isEmpty();
    }

    @Test
    void aReservationForAnExclusiveHead_givesNoSlot() {
        var head = Ticket.waiting(job("head00000000", kindSpec("build", true, 100), 9, 30 * GIB));
        var admission = offers(h1(0), filler(20 * GIB, 10 * GIB), head, small("small0000000", GIB, GIB, 100_000));

        assertThat(admission.reservation()).isEqualTo(Option.some(Admission.Reservation.reservation(id("head00000000"), host("h1"))));
        assertThat(slotIds(admission)).isEmpty();
    }

    /// Rule 7: five ordinary jobs and one slot job; the sixth place is the slot's only.
    @Test
    void theSixthPlace_isTheSlotsOnly() {
        var five = IntStream.range(0, 5)
                            .mapToObj(i -> runningJob("run" + i + "00000000", GIB, GIB, NOW, 10_000, false, false))
                            .toList();
        var queue = new ArrayList<>(five);
        queue.add(ordinary("plain0000000", 5, GIB, 100));
        queue.add(small("small0000000", GIB));
        var admission = offers(h1(30 * GIB), queue.toArray(Ticket[]::new));

        assertThat(slotIds(admission)).containsExactly("small0000000");
        assertThat(normalIds(admission)).isEmpty();
    }

    @Test
    void aSlotJob_takesNoPlaceFromTheOrdinaryOnes() {
        var queue = new ArrayList<>(IntStream.range(0, 4)
                                             .mapToObj(i -> runningJob("run" + i + "00000000", GIB, GIB, NOW, 10_000, false, false))
                                             .toList());
        queue.add(slotRunning(GIB, NOW));
        queue.add(ordinary("plain0000000", 5, GIB, 100));

        assertThat(normalIds(offers(h1(30 * GIB), queue.toArray(Ticket[]::new)))).containsExactly("plain0000000");
    }

    @Test
    void neitherASlotOfferNorAnOpenOne_reducesTheFreeMemory() {
        var first = Ticket.waiting(forecasted(job("small0000000", kindSpec("build", false, 100), 5, 4 * GIB), 4 * GIB, true));
        var walk = offers(h1(2 * GIB), first, ordinary("plain0000000", 0, 2 * GIB, 100));
        var open = Ticket.ticket(job("slotoff00000", kindSpec("build", false, 100), 0, 4 * GIB), 1, Offered.offered(host("h1"), 1, 1, at(NOW), true));

        assertThat(slotIds(walk)).containsExactly("small0000000");
        assertThat(normalIds(walk)).containsExactly("plain0000000");
        assertThat(normalIds(offers(h1(4 * GIB), open, ordinary("plain0000000", 0, 4 * GIB, 100)))).containsExactly("plain0000000");
    }

    /// The agent leaves a slot job out of `free`, so `free = H` does not say the book is empty.
    @Test
    void anExclusiveTicket_needsTheSlotJobGoneToo() {
        var exclusive = Ticket.waiting(job("alone0000000", kindSpec("build", true, 100), 5, GIB));

        assertThat(normalIds(offers(h1(40 * GIB), slotRunning(GIB, NOW), exclusive))).isEmpty();
        assertThat(normalIds(offers(h1(40 * GIB), exclusive))).containsExactly("alone0000000");
    }

    /// The head of 8 GiB finds 4 free; it starts once the ordinary job ends, and the slot job's earlier end frees nothing of `free`.
    @Test
    void theShadow_doesNotCountASlotJobsMemory() {
        var head = ordinary("head00000000", 9, 8 * GIB, 100);
        var ordinaryRow = runningJob("filler000000", 6 * GIB, 6 * GIB, NOW, 1000, false, false);
        var slotRow = runningJob("slotrun00000", 4 * GIB, 4 * GIB, NOW, 100, true, false);
        var candidate = ordinary("late00000000", 0, 2 * GIB, 500);
        var admission = offers(h1(4 * GIB), ordinaryRow, slotRow, head, candidate);

        assertThat(normalIds(admission)).containsExactly("late00000000");
    }

    /// Rule 8 and its way out: A (20) and a slot job S (6) run, T (15) fits the free memory and not the peaks.
    @Test
    void aTicketThePeaksAloneBar_isListed_andStartsOnceTheSlotJobEnded() {
        var filling = filler(20 * GIB, 20 * GIB);
        var waiting = ordinary("plain0000000", 5, 15 * GIB, 100);
        var fresh = small("small0000000", GIB);
        var held = offers(h1(20 * GIB), filling, slotRunning(6 * GIB, NOW - TEN_MINUTES), waiting, fresh);

        assertThat(held(held)).containsExactly("plain0000000");
        assertThat(slotIds(held)).isEmpty();
        assertThat(normalIds(held)).containsExactly("small0000000");

        var after = offers(h1(20 * GIB), filling, waiting, fresh);

        assertThat(normalIds(after)).startsWith("plain0000000");
        assertThat(held(after)).isEmpty();
    }

    @Test
    void thePeaksOfARunningSlotJob_alsoCountAsExactlyH() {
        var exact = offers(h1(20 * GIB), filler(20 * GIB, 20 * GIB), slotRunning(6 * GIB, NOW), ordinary("plain0000000", 5, 14 * GIB, 100));

        assertThat(normalIds(exact)).containsExactly("plain0000000");
        assertThat(held(exact)).isEmpty();
    }

    /// F is not a backfill (it would outlive the head's shadow), so it can only take the slot; a ticket found held before it forbids that.
    @Test
    void aTicketHeldByTheSlot_forbidsFurtherSlotOffersInTheWalk() {
        var filling = filler(20 * GIB, 20 * GIB);
        var running = slotRunning(6 * GIB, NOW - TEN_MINUTES);
        var head = ordinary("head00000000", 9, 38 * GIB, 100);
        var heldTicket = ordinary("plain0000000", 5, 15 * GIB, 100);
        var fresh = small("small0000000", 4 * GIB, 4 * GIB, 20_000);

        assertThat(slotIds(offers(h1(20 * GIB), filling, running, head, fresh))).containsExactly("small0000000");

        var admission = offers(h1(20 * GIB), filling, running, head, heldTicket, fresh);

        assertThat(held(admission)).containsExactly("plain0000000");
        assertThat(slotIds(admission)).isEmpty();
    }

    /// Behind a reservation: the small ticket takes the slot; the head then waits for it only as far as the peaks say.
    @Test
    void behindAReservation_aSmallTicketTakesTheSlot_andOnlyThePeaksHoldTheHead() {
        var head = ordinary("head00000000", 9, 38 * GIB, 100);
        var filling = filler(20 * GIB, 20 * GIB);
        var first = offers(h1(20 * GIB), filling, head, small("small0000000", 4 * GIB, 4 * GIB, 20_000));

        assertThat(first.reservation()).isEqualTo(Option.some(Admission.Reservation.reservation(id("head00000000"), host("h1"))));
        assertThat(slotIds(first)).containsExactly("small0000000");

        assertThat(held(offers(h1(40 * GIB), runningJob("small0000000", 4 * GIB, 4 * GIB, NOW, 20_000, true, false), head)))
            .containsExactly("head00000000");
        assertThat(normalIds(offers(h1(40 * GIB), runningJob("small0000000", 4 * GIB, 2 * GIB, NOW, 20_000, true, false), head)))
            .containsExactly("head00000000");
    }

    /// The shadow counts memory only, so a slot job holding a port the reserved head needs would delay it unseen.
    @Test
    void aSlotJob_neverHoldsAFixedPortTheReservedHeadNeeds() {
        var head = Ticket.waiting(job("head00000000", withPorts(), 9, 38 * GIB));
        var clashing = Ticket.waiting(forecasted(job("clash0000000", withPorts(), 0, 4 * GIB), 4 * GIB, true));

        var admission = offers(h1(20 * GIB), filler(20 * GIB, 20 * GIB), head, clashing);

        assertThat(admission.reservation()).isEqualTo(Option.some(Admission.Reservation.reservation(id("head00000000"), host("h1"))));
        assertThat(slotIds(admission)).isEmpty();
    }

    private static Spec withPorts() {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/pragmatica", SHA, "build",
                                          List.of("-f", "aether/pom.xml", "-pl", "forge/forge-tests", "-am", "verify", "-Pwith-e2e"),
                                          List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host", Option.some(100)),
                          64 * GIB)
                   .unwrap();
    }

    @Test
    void aHostWithASlotJob_keepsRulesSevenAndEight_afterTheSwitchWasTurnedOff() {
        var off = slotHost("h1", 40 * GIB, 20 * GIB, Option.none(), false);
        var admission = offers(off, filler(20 * GIB, 20 * GIB), slotRunning(6 * GIB, NOW), ordinary("plain0000000", 5, 15 * GIB, 100));

        assertThat(normalIds(admission)).isEmpty();
        assertThat(held(admission)).containsExactly("plain0000000");
    }

    @Test
    void anOverbookedHost_givesTheSlotByThePeaks() {
        var overbooked = slotHost("h1", 40 * GIB, 30 * GIB, Option.some(6 * GIB), true)
            .withOverbook(Option.some(Overbook.overbook(150, 1).unwrap()));

        assertThat(slotIds(offers(overbooked, filler(40 * GIB, 36 * GIB), small("small0000000", 4 * GIB)))).containsExactly("small0000000");
        assertThat(slotIds(offers(overbooked, filler(40 * GIB, 37 * GIB), small("small0000000", 4 * GIB)))).isEmpty();
    }

    /// Item 4: the mark stays from the offer through every later state of the row.
    @Test
    void theSlotMark_staysThroughTheRunningRow() {
        var offered = Ticket.ticket(job("small0000000", kindSpec("build", false, 100), 0, GIB), 1, Offered.offered(host("h1"), 1, 1, at(0), true));
        var accepted = offered.accepted(host("h1"), 1, 1, at(1));
        var cancelled = accepted.cancelledByRole(at(2)).unwrap();
        var unseen = Ticket.ticket(offered.submission(), 1, Running.running(host("h1"), 1, false, Option.none(), true));

        assertThat(accepted.state()).isEqualTo(Running.running(host("h1"), 1, false, Option.some(at(1)), true));
        assertThat(cancelled.state()).isEqualTo(Running.running(host("h1"), 1, true, Option.some(at(1)), true));
        assertThat(unseen.firstSeenOn(host("h1"), 1, at(3)).state()).isEqualTo(Running.running(host("h1"), 1, false, Option.some(at(3)), true));
    }

    /// Item 2: each poll states the room anew.
    @Test
    void aPollWithoutSlotFree_leavesNone() {
        var statement = Statement.stated(host("h1"), 1, List.of(), List.of(), List.of(), List.of());
        var stated = h1(0).reported(emptyPoll(1, 40 * GIB, 0).withSlotFree(Option.some(3 * GIB)), statement, at(1));
        var silent = stated.reported(emptyPoll(1, 40 * GIB, 0), statement, at(2));

        assertThat(stated.report().flatMap(Report::slotFree)).isEqualTo(Option.some(3 * GIB));
        assertThat(silent.report().flatMap(Report::slotFree)).isEqualTo(Option.none());
    }

    /// Rule 10: without the switch, the reported room or any forecast the result is that of a queue with none of the feature.
    @Test
    void withoutTheSwitch_theRoomOrAForecast_theWalkIsUnchanged() {
        IntStream.range(0, 300).forEach(this::assertUnchanged);
    }

    private void assertUnchanged(int seed) {
        var plain = generated(seed, false);
        var forecasts = generated(seed, true);
        var bare = view(offers(slotHost("h1", 40 * GIB, plain.free(), Option.none(), false), plain.rows()));

        assertThat(view(offers(slotHost("h1", 40 * GIB, plain.free(), Option.some(6 * GIB), false), forecasts.rows()))).as("off " + seed).isEqualTo(bare);
        assertThat(view(offers(slotHost("h1", 40 * GIB, plain.free(), Option.none(), true), forecasts.rows()))).as("no room " + seed).isEqualTo(bare);
        assertThat(view(offers(slotHost("h1", 40 * GIB, plain.free(), Option.some(6 * GIB), true), plain.rows()))).as("no forecast " + seed)
                                                                                                               .isEqualTo(bare);
    }

    private record Generated(long free, Ticket[] rows) {}

    private static Generated generated(int seed, boolean forecasts) {
        var random = new Random(seed);
        var free = random.nextLong(40) * GIB;
        var rows = new ArrayList<Ticket>();
        var running = random.nextInt(4);
        var waiting = 1 + random.nextInt(8);

        IntStream.range(0, running + waiting).forEach(i -> {
            var budget = (1 + random.nextLong(30)) * GIB;
            var peak = 1 + random.nextLong(budget);
            var small = random.nextBoolean();
            var exclusive = random.nextInt(8) == 0;
            var submission = job("gen%09d".formatted(i), kindSpec("build", exclusive, 100 + random.nextInt(2000)), random.nextInt(10), budget);
            var expected = forecasts
                           ? forecasted(submission, peak, small)
                           : submission;

            rows.add(i < running
                     ? Ticket.ticket(expected, 1, Running.running(host("h1"), 1, false, Option.some(at(NOW))))
                     : Ticket.waiting(expected));
        });

        return new Generated(free, rows.toArray(Ticket[]::new));
    }

    private static List<String> view(Admission admission) {
        var seen = new ArrayList<String>();
        admission.offers().stream().map(offer -> offer.id().text() + " " + offer.slot()).forEach(seen::add);
        admission.changed().stream().map(row -> row.id().text() + " " + row.state()).forEach(seen::add);
        seen.add(admission.reservation().toString());
        seen.add(admission.heldBySlot().toString());

        return seen;
    }
}
