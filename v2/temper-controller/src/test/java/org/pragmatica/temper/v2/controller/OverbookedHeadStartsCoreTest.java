package org.pragmatica.temper.v2.controller;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.LongStream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// O-1224: on two overbooked hosts whose really free memory moves at every poll, with small jobs arriving without end, the head of the queue starts, and no later
/// than every shadow of the host that reserves for it. Whole poll rounds run, in the order of production: the ended jobs leave, the offers of the answer before are
/// accepted, the agent's rule gives the free, the round answers. The really free memory stays below the head's budget, so the head starts only by the memory
/// the bookings give back (the worst case; more of it starts the head earlier). Small jobs have at least 15 of `H` 100 and a host takes at least five, so a host
/// at its job limit never has room for the head: from outside, that host would look like one that takes it.
class OverbookedHeadStartsCoreTest {
    private static final long H = 100;
    private static final int STEP = 5;
    private static final int PERIOD = 2 * STEP;
    private static final int HORIZON = 40_000;
    private static final int SEEDS = 300;
    private static final String HEAD = "head00000000";

    private static final class Sim {
        private final Random random;
        private final long seed;
        private final int percent;
        private final Ticket head;
        private final List<Host> hosts = new ArrayList<>();
        private final List<Long> shadows = new ArrayList<>();
        private List<Ticket> rows = new ArrayList<>();
        private int made;
        private int backfilled;

        private Sim(long seed, boolean exclusive) {
            this.seed = seed;
            random = new Random(seed);
            percent = 120 + random.nextInt(56);
            head = ticket(HEAD, 60 + random.nextInt(41), 3600, exclusive, 9, Waiting.waiting());
            rows.add(head);

            var pair = Option.some(Overbook.overbook(percent, 5 + random.nextInt(4)).unwrap());

            for (var name : List.of("h1", "h2")) {
                hosts.add(active(name, H, 1, 0, H, 0).withOverbook(pair));
                fill(name);
            }
        }

        private static Ticket ticket(String id, long budget, int deadline, boolean exclusive, int priority, TicketState state) {
            return Ticket.ticket(submission(id, spec(1, exclusive, Option.some(deadline)), priority, budget, 0, 10_000_000, Option.none()), 1, state);
        }

        private Ticket small(TicketState state) {
            return ticket("t%011d".formatted(made++), 15 + random.nextInt(30), 60 + random.nextInt(4000), false, 0, state);
        }

        private void fill(String name) {
            var job = small(Running.running(host(name), 1, false, Option.some(at(0))));

            while (book(name) + job.submission().budget() <= H * percent / 100 && bookings(name).size() < 5) {
                rows.add(job);
                job = small(Running.running(host(name), 1, false, Option.some(at(0))));
            }
        }

        private List<Ticket> bookings(String name) {
            return rows.stream()
                       .filter(row -> row.state() instanceof Running running && running.host().text().equals(name)
                                      || row.state() instanceof Offered offered && offered.host().text().equals(name))
                       .toList();
        }

        private long book(String name) {
            return budgets(bookings(name));
        }

        private static long budgets(List<Ticket> booked) {
            return booked.stream().mapToLong(row -> row.submission().budget()).sum();
        }

        private static long secondsOf(Instant instant) {
            return instant.getEpochSecond() - T0.value().getEpochSecond();
        }

        private static long since(Ticket row) {
            return row.state() instanceof Running running
                   ? secondsOf(running.since().unwrap().value())
                   : secondsOf(((Offered) row.state()).at().value().plus(Ticket.OFFER_LIFETIME));
        }

        /// The controller's bound of the row's end; [#end] is when it really ends, at a random time up to that.
        private static long bound(Ticket row) {
            return secondsOf(Admission.endOf(at(since(row)).value(), row.submission().spec().runDeadlineSeconds().unwrap()));
        }

        private long end(Ticket row) {
            return since(row) + 1 + new Random(seed * 1_000_003L + row.id().text().hashCode()).nextLong(bound(row) - since(row));
        }

        /// The second of the poll whose answer offers the head.
        private long start() {
            for (long now = STEP; now <= HORIZON; now += STEP) {
                while (rows.stream().filter(Ticket::isWaiting).count() < 5) {
                    rows.add(small(Waiting.waiting()));
                }

                if (startsAt(now, (int) (now / STEP % 2))) {
                    return now;
                }
            }

            throw new AssertionError("seed " + seed + ": the head never started within the horizon");
        }

        private boolean startsAt(long now, int index) {
            var host = hosts.get(index);
            var name = host.name().text();

            rows = new ArrayList<>(rows.stream().filter(row -> !(row.state() instanceof Running) || !bookings(name).contains(row) || end(row) > now).toList());

            var accepted = bookings(name).stream().filter(row -> row.state() instanceof Offered).map(row -> Accepted.accepted(row.id(), row.lastSeq())).toList();
            var held = bookings(name).stream().filter(row -> row.state() instanceof Running).map(Ticket::id).toList();
            var free = Math.max(H - book(name), Math.min(H * percent / 100 - book(name), random.nextLong(head.submission().budget())));
            var answer = (Answered) PollRound.round(host, poll(1, H, Math.max(0, free), accepted, held, List.of(), List.of()), List.copyOf(rows), Fleet.fleet(hosts), clock(0, now));

            hosts.set(index, answer.host());
            rows = new ArrayList<>(rows.stream()
                                       .map(row -> answer.changed().stream().filter(changed -> changed.id().equals(row.id())).findFirst().orElse(row))
                                       .toList());

            if (answer.admission().offers().stream().anyMatch(offer -> offer.id().equals(head.id()))) {
                return true;
            }

            if (answer.host().report().unwrap().reserving()) {
                backfilled += answer.admission().offers().size();
                shadows.add(shadow(bookings(name)));
            }

            return false;
        }

        /// The earliest bound by which the bookings surely leave the head its room, whatever the really free memory is.
        private long shadow(List<Ticket> booked) {
            return LongStream.concat(LongStream.of(0), booked.stream().mapToLong(Sim::bound))
                             .filter(at -> fits(booked.stream().filter(row -> bound(row) > at).toList()))
                             .min()
                             .orElseThrow();
        }

        private boolean fits(List<Ticket> left) {
            return head.submission().spec().exclusive()
                   ? left.isEmpty()
                   : H - budgets(left) >= head.submission().budget();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theHeadStarts_noLaterThanEveryShadowOfTheHostThatReservesForIt(boolean exclusive) {
        int reserved = 0;
        int backfilled = 0;

        for (long seed = 0; seed < SEEDS; seed++) {
            var sim = new Sim(seed, exclusive);
            long start = sim.start();

            for (long shadow : sim.shadows) {
                assertThat(start).as("seed %d: the head's start against a shadow of the reserving host", seed).isLessThanOrEqualTo(shadow + PERIOD);
            }

            reserved += sim.shadows.isEmpty() ? 0 : 1;
            backfilled += sim.backfilled;
        }

        assertThat(reserved).as("seeds with a reservation").isGreaterThan(SEEDS / 2);
        assertThat(backfilled).as("jobs started on the reserving host before the head").isGreaterThan(SEEDS / 10);
    }
}
