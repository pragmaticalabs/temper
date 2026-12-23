package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;


/// temper#576: at most five jobs per host, counted over the host's RUNNING rows, its open offers and this poll's own offers. Memory is free throughout, so only the place decides.
class JobsPerHostCapCoreTest {
    private static final long NOW = 10;

    private final Host h1 = active("h1", 1000, 1, 0, 1000, 500);
    private final Fleet fleet = Fleet.fleet(List.of(h1));

    private static List<Ticket> jobs(int running, int offered) {
        var rows = new ArrayList<Ticket>();

        IntStream.range(0, running).forEach(i -> rows.add(running("run" + i + "00000000", "h1", 1)));
        IntStream.range(0, offered).forEach(i -> rows.add(offered("off" + i + "00000000", "h1", 1, i + 2, NOW)));

        return rows;
    }

    private Admission offers(List<Ticket> rows, Ticket... queued) {
        var queue = new ArrayList<>(rows);
        queue.addAll(List.of(queued));

        return Admission.offers(queue, fleet, h1.name(), clock(0, NOW));
    }

    private static List<String> offeredIds(Admission admission) {
        return admission.offers().stream().map(offer -> offer.id().text()).toList();
    }

    @Test
    void fiveRunning_andFreeMemory_isOfferedNothing() {
        assertThat(offeredIds(offers(jobs(5, 0), waiting("head00000000", 0, 1)))).isEmpty();
    }

    @Test
    void fourRunning_andTwoTicketsThatFit_isOfferedOne() {
        assertThat(offeredIds(offers(jobs(4, 0), waiting("head00000000", 5, 1), waiting("late00000000", 0, 1)))).containsExactly("head00000000");
    }

    @Test
    void openOffers_takePlacesToo() {
        assertThat(offeredIds(offers(jobs(3, 2), waiting("head00000000", 0, 1)))).isEmpty();
        assertThat(offeredIds(offers(jobs(2, 2), waiting("head00000000", 0, 1)))).containsExactly("head00000000");
    }

    @Test
    void aHeadThatLacksAPlace_reserves_andStartsBeforeALaterTicketWhenAJobEnds() {
        var head = waiting("head00000000", 5, 100);
        var late = waiting("late00000000", 0, 1);
        var full = offers(jobs(5, 0), head, late);

        assertThat(full.reservation()).isEqualTo(Option.some(Admission.Reservation.reservation(id("head00000000"), host("h1"))));
        assertThat(offeredIds(full)).isEmpty();
        assertThat(offeredIds(offers(jobs(4, 0), head, late))).containsExactly("head00000000");
    }

    @Test
    void aHostFullByOpenOffers_isNotTheHostAHeadWaitsFor() {
        var h2 = active("h2", 1000, 1, 0, 1000, 900);
        var both = Fleet.fleet(List.of(h1, h2));
        var queue = new ArrayList<>(jobs(5, 0));
        IntStream.range(0, 5).forEach(i -> queue.add(offered("two" + i + "00000000", "h2", 1, i + 9, NOW)));
        queue.add(waiting("head00000000", 5, 100));

        assertThat(Admission.offers(queue, both, h1.name(), clock(0, NOW)).reservation())
            .isEqualTo(Option.some(Admission.Reservation.reservation(id("head00000000"), host("h1"))));
    }
}
