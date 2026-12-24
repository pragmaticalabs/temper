package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;


/// temper#576: at most five jobs on a host (more on one with memory for them, 7 GiB a job), counted over the host's RUNNING rows, its open offers and this poll's own offers. Memory is free throughout, so only the place decides.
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

    /// A cloud builder (H 25.1 GiB) and bigboy (11.2) keep five places; a 64 GB server (H about 57 GiB) has eight, and the ninth ticket waits.
    @Test
    void aHostWithMoreMemory_hasAPlaceForEachFullSevenGiB() {
        assertThat(Admission.maxJobs(active("h1", 25 * GIB, 1, 0, 25 * GIB, GIB))).isEqualTo(5);
        assertThat(Admission.maxJobs(active("h1", 42 * GIB - 1, 1, 0, 42 * GIB, GIB))).isEqualTo(5);
        assertThat(Admission.maxJobs(active("h1", 42 * GIB, 1, 0, 42 * GIB, GIB))).isEqualTo(6);
        assertThat(Admission.maxJobs(active("h1", 57 * GIB, 1, 0, 57 * GIB, GIB))).isEqualTo(8);

        var large = active("h1", 57 * GIB, 1, 0, 57 * GIB, 20 * GIB);
        var seven = new ArrayList<>(jobs(7, 0));
        seven.add(waiting("head00000000", 5, 1));
        seven.add(waiting("late00000000", 0, 1));

        assertThat(offeredIds(Admission.offers(seven, Fleet.fleet(List.of(large)), large.name(), clock(0, NOW)))).containsExactly("head00000000");
    }

    /// h2 has free memory and no place, so it does not count as a host that takes the head now: the head reserves, as before on the host with the most free.
    @Test
    void aHostFullByOpenOffers_doesNotCountAsAHostThatTakesTheHead() {
        var h2 = active("h2", 1000, 1, 0, 1000, 900);
        var queue = fullByOffers("h2");
        queue.addAll(jobs(5, 0));
        queue.add(waiting("head00000000", 5, 100));

        assertThat(Admission.offers(queue, Fleet.fleet(List.of(h1, h2)), h1.name(), clock(0, NOW)).reservation())
            .isEqualTo(Option.some(Admission.Reservation.reservation(id("head00000000"), host("h2"))));
    }

    /// A re-book avoids h1 only while another host could take it, and a host without a place cannot.
    @Test
    void aReBookIsOfferedOnTheHostItAvoids_whenTheOtherHostHasNoPlace() {
        var h2 = active("h2", 1000, 1, 0, 1000, 900);
        var queue = fullByOffers("h2");
        queue.add(avoidingH1(waiting("head00000000", 0, 1).submission()));

        assertThat(offeredIds(Admission.offers(queue, Fleet.fleet(List.of(h1, h2)), h1.name(), clock(0, NOW))))
            .containsExactly("head00000000");
    }

    private static List<Ticket> fullByOffers(String host) {
        var rows = new ArrayList<Ticket>();
        IntStream.range(0, 5).forEach(i -> rows.add(offered("two" + i + "00000000", host, 1, i + 9, NOW)));

        return rows;
    }

    private static Ticket avoidingH1(Submission base) {
        var link = RebookLink.rebookLink(id("original0001"), Option.some(host("h1")), false, false);

        return Ticket.waiting(Submission.submission(base.id(), base.spec(), base.priority(), base.submittedAt(), base.deadline(),
                                                    base.budget(), base.pin(), base.source(), base.dedupKey(), Option.some(link)));
    }
}
