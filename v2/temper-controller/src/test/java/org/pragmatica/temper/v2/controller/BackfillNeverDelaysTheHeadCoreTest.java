package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// C-AD4-1 property: over seeded random queues and one-host fleets, the head's start with backfill is never later than without it.
/// Time is simulated: polls every 30 s, an offer is accepted at the next poll, a job ends at `since + run_deadline` (the agent's
/// RuntimeMaxSec, the worst case). Without backfill the reserved host gets no other offer, so the head starts at the first poll by which
/// the initial jobs have released enough budget. The failing message names the seed.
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

    private static long end(Ticket job) {
        var since = ((Running) job.state()).since().or(at(0));

        return since.value().getEpochSecond() - T0.value().getEpochSecond() + job.submission().spec().runDeadlineSeconds().or(0);
    }

    /// The first poll at which the initial jobs alone leave room for the head.
    private static long startWithout(Case generated) {
        for (long poll = 0; poll <= HORIZON; poll += POLL) {
            long at = poll;
            long held = generated.jobs().stream().filter(job -> end(job) > at).mapToLong(job -> job.submission().budget()).sum();

            if (generated.hNominal() - held >= generated.head().submission().budget()) {
                return poll;
            }
        }

        return -1;
    }

    private static long startWith(Case generated, long seed, int[] backfilled) {
        var rows = new ArrayList<Ticket>(generated.jobs());

        rows.add(generated.head());
        rows.addAll(generated.waiting());

        for (long poll = 0; poll <= HORIZON; poll += POLL) {
            rows = ended(accepted(rows, poll), poll);
            long free = generated.hNominal() - rows.stream().filter(row -> row.state() instanceof Running).mapToLong(row -> row.submission().budget()).sum();
            var polling = active("c15", generated.hNominal(), 1, poll, generated.hNominal(), free);
            var other = active("c14", 1, 1, poll, 1, 0);
            var admission = Admission.offers(List.copyOf(rows), Fleet.fleet(List.of(polling, other)), C15, clock(0, poll));

            if (admission.offers().stream().anyMatch(offer -> offer.id().equals(generated.head().id()))) {
                return poll;
            }

            backfilled[0] += admission.offers().size();
            rows = applied(rows, admission);
        }

        throw new AssertionError("seed " + seed + ": the head never started within the horizon");
    }

    private static ArrayList<Ticket> accepted(List<Ticket> rows, long poll) {
        return new ArrayList<>(rows.stream()
                                   .map(row -> row.state() instanceof Offered offered
                                               ? row.accepted(offered.host(), offered.epoch(), offered.seq(), at(poll))
                                               : row)
                                   .toList());
    }

    private static ArrayList<Ticket> ended(List<Ticket> rows, long poll) {
        return new ArrayList<>(rows.stream().filter(row -> !(row.state() instanceof Running) || end(row) > poll).toList());
    }

    private static ArrayList<Ticket> applied(List<Ticket> rows, Admission admission) {
        return new ArrayList<>(rows.stream()
                                   .map(row -> admission.changed().stream().filter(changed -> changed.id().equals(row.id())).findFirst().orElse(row))
                                   .toList());
    }

    @Test
    void theHeadStartsNoLaterWithBackfillThanWithout_overSeededQueues() {
        int cases = 0;
        int[] backfilled = {0};

        for (long seed = 0; seed < SEEDS; seed++) {
            for (var c : generated(seed).stream().toList()) {
                long with = startWith(c, seed, backfilled);

                assertThat(with).as("seed %d: head start with backfill vs without", seed).isLessThanOrEqualTo(startWithout(c));
                cases++;
            }
        }

        assertThat(cases).as("generated cases").isGreaterThan(SEEDS / 4);
        assertThat(backfilled[0]).as("backfill offers made across the cases (the property is not vacuous)").isGreaterThan(cases / 4);
    }
}
