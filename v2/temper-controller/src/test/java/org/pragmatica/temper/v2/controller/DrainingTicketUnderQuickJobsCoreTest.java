package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;


/// vert602 F1 (temper#602): a ticket that must wait for its host to drain (exclusive, or wider than what is free) starts although small jobs keep coming.
/// Breaking input: two quick jobs run, one ends and one more is submitted every ten minutes, so the host is never empty by itself.
class DrainingTicketUnderQuickJobsCoreTest {
    private static final long FAR = 100_000_000L;

    private static Spec probeSpec(List<String> tests, boolean exclusive) {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", List.of("verify"), tests, List.of(), Option.none(), 1, false,
                                          List.of(), exclusive, "host", Option.some(2700)),
                          64 * GIB)
                   .unwrap();
    }

    private static Ticket quickJob(int n, long at) {
        return Ticket.waiting(submission(String.format("q%011d", n), probeSpec(List.of("FooTest"), false), 0, 6 * GIB, at, FAR, Option.none()));
    }

    /// Two small jobs run, one ends and one new one is submitted every ten minutes. Returns the round in which `waiter` was offered, or -1.
    private int roundOffering(Ticket waiter) {
        var h = 40 * GIB;
        var running = new ArrayList<Ticket>();
        var waiting = new ArrayList<Ticket>(List.of(waiter));
        var next = 0;

        for (var i = 0; i < 2; i++) {
            var job = quickJob(next++, 0);
            var offered = Admission.offers(List.of(job), Fleet.fleet(List.of(active("h1", h, 1, 0, h, h))), host("h1"), clock(0, 0)).changed().getFirst();
            running.add(offered.accepted(host("h1"), 1, offered.lastSeq(), at(i * 600)));
        }

        for (var round = 2; round < 100; round++) {
            var now = round * 600L;

            if (!running.isEmpty()) {
                running.removeFirst();
            }
            waiting.add(quickJob(next++, now));

            var queue = new ArrayList<Ticket>(running);
            queue.addAll(waiting);
            var free = h - running.stream().mapToLong(row -> row.submission().budget()).sum();
            var admission = Admission.offers(queue, Fleet.fleet(List.of(active("h1", h, 1, now, h, free))), host("h1"), clock(now - 1, now));

            for (var offer : admission.offers()) {
                if (offer.id().equals(waiter.id())) {
                    return round;
                }
                var row = admission.changed().stream().filter(ticket -> ticket.id().equals(offer.id())).findFirst().orElseThrow();
                waiting.removeIf(ticket -> ticket.id().equals(offer.id()));
                running.add(row.accepted(host("h1"), 1, row.lastSeq(), at(now)));
            }
        }

        return -1;
    }

    @Test
    void anExclusiveTicket_startsUnderASteadyStreamOfSmallJobs() {
        var waiter = Ticket.waiting(submission("excl00000000", probeSpec(List.of(), true), 0, 4 * GIB, 1, FAR, Option.none()));

        assertThat(roundOffering(waiter)).as("round in which the exclusive ticket was offered").isPositive();
    }

    @Test
    void aWidePinnedTicket_startsUnderASteadyStreamOfSmallJobs() {
        var waiter = Ticket.waiting(submission("wide00000000", probeSpec(List.of(), false), 0, 32 * GIB, 1, FAR, Option.some(host("h1"))));

        assertThat(roundOffering(waiter)).as("round in which the 32 GiB pinned ticket was offered").isPositive();
    }
}
