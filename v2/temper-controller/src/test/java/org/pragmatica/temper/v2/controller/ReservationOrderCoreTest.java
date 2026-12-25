package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.controller.Admission.Reservation;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// temper#598: among the tickets that have waited an hour the submit time decides alone. The fleets are simulated poll by poll, each job running to its deadline.
/// Breaking inputs: raised tickets that are old themselves on both sides of one old low one; random fleets with pins, exclusive tickets, priorities and long queues.
class ReservationOrderCoreTest {
    private static final long HOUR = Admission.AGED.toSeconds();
    private static final String LOW = "oldlow000000";

    private static final class Sim {
        private final List<Host> hosts = new ArrayList<>();
        private final List<Ticket> rows = new ArrayList<>();
        private final Map<String, Long> sizes = new HashMap<>();
        private final Map<String, Long> ends = new HashMap<>();
        private final Map<String, Long> started = new HashMap<>();
        private long now;

        void host(String name, long size) {
            sizes.put(name, size);
            hosts.add(active(name, size, 1, now, size, size));
        }

        void ticket(String id, int priority, long budget, long submitted, int seconds, boolean exclusive, Option<String> pin) {
            rows.add(Ticket.waiting(submission(id, spec(1, exclusive, Option.some(seconds)), priority, budget, submitted, 10_000_000, pin.map(Fixtures::host))));
        }

        private List<Ticket> runningOn(Host host) {
            return rows.stream().filter(row -> row.state() instanceof Running running && running.host().equals(host.name())).toList();
        }

        private long free(Host host) {
            return sizes.get(host.name().text()) - runningOn(host).stream().mapToLong(row -> row.submission().budget()).sum();
        }

        private Host polledNow(Host old) {
            var name = old.name().text();
            var next = active(name, sizes.get(name), 1, now, sizes.get(name), free(old));

            return old.report().flatMap(Report::hold).map(ticket -> next.reserved(ticket, at(now))).or(next);
        }

        /// The tickets in the queue at this moment.
        private List<Ticket> visible() {
            return rows.stream().filter(row -> !row.isWaiting() || !row.submission().submittedAt().value().isAfter(at(now).value())).toList();
        }

        /// The poll of one host as the others stand; its offers start at once.
        Admission poll(int index) {
            rows.removeIf(row -> row.state() instanceof Running && ends.get(row.id().text()) <= now);
            hosts.replaceAll(this::polledNow);

            var host = hosts.get(index);
            var before = visible();
            var admission = Admission.offers(before, Fleet.fleet(hosts), host.name(), clock(0, now));

            assertThat(admission.reservations().stream().map(Reservation::host)).as("at %d: one reservation on a host", now).doesNotHaveDuplicates();
            assertInOrder(before, host, admission);
            hosts.set(index, admission.reservationOn(host.name()).map(held -> host.reserved(held.head(), at(now))).or(() -> host.unreserved(at(now))));
            admission.changed().stream().filter(row -> row.state() instanceof Offered).forEach(row -> start(row, host));
            return admission;
        }

        private void start(Ticket row, Host host) {
            rows.removeIf(each -> each.id().equals(row.id()));
            rows.add(Ticket.ticket(row.submission(), 1, Running.running(host.name(), 1, false, Option.some(at(now)))));
            ends.put(row.id().text(), now + row.submission().spec().runDeadlineSeconds().or(0));
            started.put(row.id().text(), now);
        }

        /// The jobs that count against the bound of the host; an exclusive one takes every place.
        private long jobsOn(Host host) {
            return runningOn(host).stream().mapToLong(row -> row.submission().exclusive() ? Admission.JOBS_PER_HOST : 1).sum();
        }

        private boolean fits(Ticket row, long free, boolean empty) {
            return row.submission().exclusive()
                   ? empty
                   : row.submission().budget() <= free;
        }

        private boolean couldRun(Ticket row, Host host) {
            return !row.submission().pinnedElsewhere(host.name()) && row.submission().budget() <= host.hNominal();
        }

        /// The rule, told again without the walk: of the old tickets that this host could run, oldest first, each starts here while it fits. The first that does not and fits on no
        /// other host waits at a host of its own, or at none when each host that could run it is held for an older one; when that host is this one, what is offered beside it
        /// is a backfill, whose bound `BackfillNeverDelaysTheHeadCoreTest` pins.
        private void assertInOrder(List<Ticket> before, Host host, Admission admission) {
            var offered = admission.offers().stream().map(Offer::id).toList();
            long free = free(host);
            long jobs = jobsOn(host);
            var old = before.stream()
                            .filter(Ticket::isWaiting)
                            .filter(row -> at(now).value().getEpochSecond() - row.submission().submittedAt().value().getEpochSecond() > HOUR)
                            .filter(row -> couldRun(row, host))
                            .sorted(Comparator.comparing((Ticket row) -> row.submission().submittedAt().value()).thenComparing(row -> row.id().text()))
                            .toList();

            for (var row : old) {
                if (jobs < Admission.JOBS_PER_HOST && fits(row, free, jobs == 0)) {
                    assertThat(offered).as("at %d on %s: %s is the oldest and fits", now, host.name().text(), row.id().text()).contains(row.id());
                    free = row.submission().exclusive() ? 0 : free - row.submission().budget();
                    jobs = row.submission().exclusive() ? Admission.JOBS_PER_HOST : jobs + 1;
                    continue;
                }

                var waitsAt = admission.reservations().stream().filter(held -> held.head().equals(row.id())).map(Reservation::host).toList();

                if (waitsAt.contains(host.name())) {
                    return;
                }

                assertThat(!waitsAt.isEmpty() || fitsElsewhere(row, host) || admission.reservationOn(host.name()).isPresent())
                    .as("at %d on %s: %s could run here, fits nowhere and has no host", now, host.name().text(), row.id().text())
                    .isTrue();
            }
        }

        private boolean fitsElsewhere(Ticket row, Host host) {
            return hosts.stream()
                        .filter(other -> !other.name().equals(host.name()))
                        .anyMatch(other -> couldRun(row, other) && fits(row, free(other), runningOn(other).isEmpty()));
        }
    }

    /// A raised large ticket that is older, then the low one, then `younger` raised ones, all past the hour when the running jobs end: the low one starts after the first alone.
    private static void lowOneAmongRaised(int hosts, int younger) {
        var sim = new Sim();

        for (int i = 0; i < hosts; i++) {
            sim.host("h" + i, 100);
            sim.ticket("run" + i + "00000000", 9, 100, 0, 4000 + i * 900, false, Option.none());
        }

        sim.now = 10;

        for (int i = 0; i < hosts; i++) {
            sim.poll(i);
        }

        sim.ticket("first0000000", 5, 90, 15, 3600, false, Option.none());
        sim.ticket(LOW, 0, 90, 20, 3600, false, Option.none());

        for (int n = 0; n < younger; n++) {
            sim.ticket("raised%06d".formatted(n), 5, 90, 30 + n, 3600, false, Option.none());
        }

        int index = 0;

        for (sim.now = 3700; sim.now < 100_000 && !sim.started.containsKey(LOW); sim.now += 10) {
            sim.poll(index++ % hosts);
        }

        assertThat(sim.started).as("%d hosts, %d raised", hosts, younger).containsKey(LOW);
        assertThat(sim.started.keySet()).as("%d hosts, %d raised: started before the low one", hosts, younger).noneMatch(id -> id.startsWith("raised"));
        assertThat(sim.started.get(LOW)).as("%d hosts, %d raised", hosts, younger).isLessThanOrEqualTo(4000 + 3600 + 60);
    }

    /// However many raised tickets wait, only the one that is older goes first.
    @Test
    void amongRaisedTickets_theOldLowOneWaitsOnlyForTheOlderOne() {
        for (int hosts = 1; hosts <= 2; hosts++) {
            for (int younger : new int[]{5, 20}) {
                lowOneAmongRaised(hosts, younger);
            }
        }
    }

    /// The raised tickets come one by one and none is older: at most one of them starts before the low one, on the host where the low one could run.
    @Test
    void underASteadyFlowOfLargeRaisedTickets_atMostOneStartsBeforeTheOldLowOne() {
        var sim = new Sim();

        sim.host("h0", 100);
        sim.ticket("run000000000", 9, 100, 0, 1800, false, Option.none());
        sim.now = 10;
        sim.poll(0);
        sim.ticket(LOW, 0, 90, 20, 3600, false, Option.none());

        for (int n = 0; n < 60; n++) {
            sim.ticket("raised%06d".formatted(n), 5, 90, 30 + n * 1500L, 3600, false, Option.none());
        }

        for (sim.now = 20; sim.now < 100_000 && !sim.started.containsKey(LOW); sim.now += 10) {
            sim.poll(0);
        }

        assertThat(sim.started).containsKey(LOW);
        assertThat(sim.started.keySet().stream().filter(id -> id.startsWith("raised")).count()).isLessThanOrEqualTo(1);
    }

    /// Every poll is held to the rule by `assertInOrder`, and every ticket starts.
    @Test
    void overRandomFleets_theOldTicketsStartInTheOrderOfTheirSubmission_andNoneIsLeft() {
        int heldOld = 0;

        for (long seed = 0; seed < 300; seed++) {
            var random = new Random(seed);
            var sim = new Sim();
            int count = 1 + random.nextInt(3);

            for (int i = 0; i < count; i++) {
                sim.host("h" + i, 40 + 20L * random.nextInt(4));
            }

            int tickets = 6 + random.nextInt(14);

            for (int n = 0; n < tickets; n++) {
                var pin = random.nextInt(5) == 0 ? Option.some("h" + random.nextInt(count)) : Option.<String>none();
                long size = pin.map(sim.sizes::get).or(sim.sizes.values().stream().mapToLong(Long::longValue).max().orElse(0));
                long budget = random.nextBoolean() ? 1 + random.nextInt(20) : 1 + (long) random.nextInt((int) size);

                sim.ticket("t%011d".formatted(n), random.nextInt(8), budget, random.nextInt(3000), 300 + random.nextInt(6000), random.nextInt(10) == 0, pin);
            }

            for (sim.now = 10; sim.now < 400_000 && sim.started.size() < tickets; sim.now += 5 + random.nextInt(50)) {
                var admission = sim.poll(random.nextInt(count));

                heldOld += sim.now > HOUR + 3000 && !admission.reservations().isEmpty() ? 1 : 0;
            }

            assertThat(sim.started).as("seed %d: every ticket started", seed).hasSize(tickets);
        }

        assertThat(heldOld).as("polls with a reservation when every ticket is old").isGreaterThan(300);
    }
}
