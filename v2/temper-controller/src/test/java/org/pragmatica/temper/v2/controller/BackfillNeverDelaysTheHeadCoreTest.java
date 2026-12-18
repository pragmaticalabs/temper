package org.pragmatica.temper.v2.controller;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.verdict.SealBound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// C-AD4-1 (amendment 2) properties over seeded random queues and one-host fleets. Time is simulated: polls every 30 s; an offer is accepted
/// some time (0..OFFER_LIFETIME) after it was made, the unit starts some time (0..PREPARE) after the accept. The failing messages name the seed.
/// (a) With every initial job running to its bound (its unit started the full PREPARE after the accept, so the controller's estimate is exact up to the skew margin), the head starts no later with backfill than without it (without backfill the reserved host gets
/// no other offer, so the head starts at the first poll by which the initial jobs have released enough budget).
/// (a2) With rows ending early, against the world without backfill the head can wait until the end bound of the latest admitted candidate (at most the
/// shadow), no longer: it starts no later than the later of its start without backfill and that end bound.
/// (b) With rows ending early (each at a random time up to its bound), the head starts no later than the shadow computed from the rows'
/// bounds at each backfill decision. This is the EASY guarantee; a comparison against the world without backfill does not hold there.
class BackfillNeverDelaysTheHeadCoreTest {
    private static final int POLL = 30;
    private static final int HORIZON = 30000;
    private static final int SEEDS = 400;
    private static final HostName C15 = host("c15");

    /// One generated case: the initial jobs, the head, and the waiting tickets behind it.
    private record Case(long hNominal, Ticket head, List<Ticket> jobs, List<Ticket> waiting) {}

    private static Ticket withDeadline(String id, long budget, int deadline, boolean exclusive, int priority, long submitted, TicketState state, long seq) {
        return Ticket.ticket(Fixtures.submission(id, spec(1, exclusive, Option.some(deadline)), priority, budget, submitted, 86400, Option.none()), seq, state);
    }

    private static Option<Case> generated(long seed) {
        var random = new Random(seed);
        long h = 100 + random.nextInt(100);
        long headBudget = h / 2 + 1 + random.nextInt((int) (h / 2));
        var jobs = new ArrayList<Ticket>();
        long used = 0;

        for (int i = 0, n = 1 + random.nextInt(4); i < n; i++) {
            long budget = 5 + random.nextInt(40);
            long age = random.nextInt(3000);
            int deadline = (int) age + 100 + random.nextInt(7200);

            jobs.add(withDeadline("job" + "%09d".formatted(i), budget, deadline, false, 0, 0, Running.running(C15, 1, false, Option.some(at(-age))), 1));
            used += budget;
        }

        var waiting = new ArrayList<Ticket>();

        for (int i = 0, n = 1 + random.nextInt(8); i < n; i++) {
            waiting.add(withDeadline("tkt" + "%09d".formatted(i),
                                     5 + random.nextInt(60),
                                     60 + random.nextInt(20000),
                                     random.nextInt(10) == 0,
                                     0,
                                     1 + i,
                                     TicketState.Waiting.waiting(),
                                     0));
        }

        var head = withDeadline("head00000000", headBudget, 3600, false, 5, 0, TicketState.Waiting.waiting(), 0);

        return used <= h && h - used < headBudget
               ? Option.some(new Case(h, head, jobs, waiting))
               : Option.none();
    }

    private static long secondsOf(Instant instant) {
        return instant.getEpochSecond() - T0.value().getEpochSecond();
    }

    private static long bound(Ticket row) {
        var since = switch (row.state()) {
            case Running running -> running.since().or(at(0));
            case Offered offered -> offered.at();
            default -> at(0);
        };

        return secondsOf(Admission.endOf(since.value(), row.submission().spec().runDeadlineSeconds().or(0)));
    }

    /// The simulation: `early` ends every row at a random time up to its bound. Otherwise a row ends at its unit's start plus its run deadline, the unit
    /// starting up to `SealBound.PREPARE` after the accept (`RuntimeMaxSec` counts from the start): an initial job after `jobPreparation` (the full `PREPARE`
    /// puts its end at the controller's bound less the skew `MARGIN`), a row accepted by this simulation after
    /// a random preparation up to `PREPARE`.
    private record Sim(Case generated, long seed, boolean early, long jobPreparation) {
        long end(Ticket row) {
            var bound = bound(row);

            return early
                   ? random(row, 1).nextLong(Math.max(1, bound)) + 1
                   : bound - SealBound.PREPARE.toSeconds() - Admission.MARGIN.toSeconds() + prepared(row);
        }

        private long prepared(Ticket row) {
            return row.id().text().startsWith("tkt")
                   ? random(row, 2).nextInt((int) SealBound.PREPARE.toSeconds() + 1)
                   : jobPreparation;
        }

        long gap(Ticket row) {
            return random(row, 3).nextInt((int) Ticket.OFFER_LIFETIME.toSeconds() + 1);
        }

        private Random random(Ticket row, int salt) {
            return new Random(seed * 1_000_003L + row.id().text().hashCode() * 31L + salt);
        }

        /// The first poll at which the initial jobs alone leave room for the head.
        long startWithout() {
            for (long poll = 0; poll <= HORIZON; poll += POLL) {
                long at = poll;
                long held = generated.jobs().stream().filter(job -> end(job) > at).mapToLong(job -> job.submission().budget()).sum();

                if (generated.hNominal() - held >= generated.head().submission().budget()) {
                    return poll;
                }
            }

            return -1;
        }

        /// The head's start poll; `shadows` collects, per poll that offers a backfill, the shadow computed from the rows' bounds.
        long startWith(int[] backfilled, List<Long> shadows) {
            return startWith(backfilled, shadows, new ArrayList<>());
        }

        /// As above; `candidateEnds` collects the end bound the controller computed for every candidate it admitted before the head started.
        long startWith(int[] backfilled, List<Long> shadows, List<Long> candidateEnds) {
            var rows = new ArrayList<Ticket>(generated.jobs());

            rows.add(generated.head());
            rows.addAll(generated.waiting());

            for (long poll = 0; poll <= HORIZON; poll += POLL) {
                rows = ended(accepted(rows), poll);
                long free = generated.hNominal() - rows.stream().filter(row -> row.state() instanceof Running).mapToLong(row -> row.submission().budget()).sum();
                var polling = active("c15", generated.hNominal(), 1, poll, generated.hNominal(), free);
                var other = active("c14", 1, 1, poll, 1, 0);
                var admission = Admission.offers(List.copyOf(rows), Fleet.fleet(List.of(polling, other)), C15, clock(0, poll));

                if (admission.offers().stream().anyMatch(offer -> offer.id().equals(generated.head().id()))) {
                    return poll;
                }

                if (!admission.offers().isEmpty()) {
                    backfilled[0] += admission.offers().size();
                    admission.changed().stream().filter(row -> row.state() instanceof Offered).forEach(row -> candidateEnds.add(endBoundAtOffer(row)));
                    shadow(rows, free).ifPresent(shadows::add);
                }

                rows = applied(rows, admission);
            }

            throw new AssertionError("seed " + seed + ": the head never started within the horizon");
        }

        /// The end bound the controller gave an offered candidate: its accept (offer time plus `OFFER_LIFETIME`) plus `PREPARE`, the run deadline and `MARGIN`.
        private static long endBoundAtOffer(Ticket offered) {
            var at = ((Offered) offered.state()).at().value().plus(Ticket.OFFER_LIFETIME);

            return secondsOf(Admission.endOf(at, offered.submission().spec().runDeadlineSeconds().or(0)));
        }

        /// The earliest bound end of a `RUNNING` row by which the head fits (free plus the budgets of the rows bounded by then).
        private Optional<Long> shadow(List<Ticket> rows, long free) {
            var running = rows.stream().filter(row -> row.state() instanceof Running).toList();

            return running.stream()
                          .map(row -> bound(row))
                          .filter(at -> free + running.stream().filter(row -> bound(row) <= at).mapToLong(row -> row.submission().budget()).sum() >= generated.head().submission().budget())
                          .min(Long::compare);
        }

        private ArrayList<Ticket> accepted(List<Ticket> rows) {
            return new ArrayList<>(rows.stream()
                                       .map(row -> row.state() instanceof Offered offered
                                                   ? row.accepted(offered.host(), offered.epoch(), offered.seq(), at(secondsOf(offered.at().value()) + gap(row)))
                                                   : row)
                                       .toList());
        }

        private ArrayList<Ticket> ended(List<Ticket> rows, long poll) {
            return new ArrayList<>(rows.stream().filter(row -> !(row.state() instanceof Running) || end(row) > poll).toList());
        }
    }

    private static ArrayList<Ticket> applied(List<Ticket> rows, Admission admission) {
        return new ArrayList<>(rows.stream()
                                   .map(row -> admission.changed().stream().filter(changed -> changed.id().equals(row.id())).findFirst().orElse(row))
                                   .toList());
    }

    @Test
    void withEveryRowRunningToItsBound_andPreparationModelled_theHeadStartsNoLaterWithBackfillThanWithout() {
        int cases = 0;
        int[] backfilled = {0};

        for (long seed = 0; seed < SEEDS; seed++) {
            for (var c : generated(seed).stream().toList()) {
                var sim = new Sim(c, seed, false, SealBound.PREPARE.toSeconds());
                long with = sim.startWith(backfilled, new ArrayList<>());

                assertThat(with).as("seed %d: head start with backfill vs without", seed).isLessThanOrEqualTo(sim.startWithout());
                cases++;
            }
        }

        assertThat(cases).as("generated cases").isGreaterThan(SEEDS / 4);
        assertThat(backfilled[0]).as("backfill offers made across the cases (the property is not vacuous)").isGreaterThan(cases / 4);
    }

    @Test
    void withRowsEndingEarly_theHeadStartsNoLaterThanTheLatestOfItsStartWithoutBackfillAndTheEndBoundOfTheLatestAdmittedCandidate() {
        int cases = 0;
        int[] backfilled = {0};

        for (long seed = 0; seed < SEEDS; seed++) {
            for (var c : generated(seed).stream().toList()) {
                var sim = new Sim(c, seed, true, 0);
                var candidateEnds = new ArrayList<Long>();
                long with = sim.startWith(backfilled, new ArrayList<>(), candidateEnds);
                long latest = Math.max(sim.startWithout(), (candidateEnds.stream().mapToLong(Long::longValue).max().orElse(0) + POLL - 1) / POLL * POLL);

                assertThat(with).as("seed %d: head start with backfill vs max(start without backfill, latest admitted candidate's end bound)", seed).isLessThanOrEqualTo(latest);
                cases++;
            }
        }

        assertThat(cases).as("generated cases").isGreaterThan(SEEDS / 4);
        assertThat(backfilled[0]).as("backfill offers made across the cases (the property is not vacuous)").isGreaterThan(cases / 4);
    }

    @Test
    void withRowsEndingEarly_theHeadStartsNoLaterThanTheShadowComputedAtEachBackfill() {
        int cases = 0;
        int[] backfilled = {0};

        for (long seed = 0; seed < SEEDS; seed++) {
            for (var c : generated(seed).stream().toList()) {
                var shadows = new ArrayList<Long>();
                long with = new Sim(c, seed, true, 0).startWith(backfilled, shadows);

                for (long shadow : shadows) {
                    assertThat(with).as("seed %d: head start vs the shadow computed at a backfill decision", seed).isLessThanOrEqualTo((shadow + POLL - 1) / POLL * POLL);
                }

                cases++;
            }
        }

        assertThat(cases).as("generated cases").isGreaterThan(SEEDS / 4);
        assertThat(backfilled[0]).as("seeded cases with early finishes: backfill offers made (the property is not vacuous)").isGreaterThan(cases / 4);
    }
}
