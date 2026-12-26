package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Admission.Reservation;
import org.pragmatica.temper.v2.controller.PollRound.Answered;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// The hold itself (temper#598): whose it is, and which of two that were taken at once stays.
class ReservationHoldCoreTest {
    private static final Ticket HEAD = waiting("head00000000", 5, 90);
    private static final Ticket SMALL = waiting("small0000000", 0, 10);

    private static Host busy(String name, long lastPoll, long free) {
        return active(name, 100, 1, lastPoll, 100, free);
    }

    private static Answered poll(Host host, Host other, long now, Ticket... rows) {
        return (Answered) PollRound.round(host, emptyPoll(1, 100, 40), List.of(rows), Fleet.fleet(List.of(host, other)), clock(0, now));
    }

    private static List<Reservation> onHost(String name) {
        return List.of(Reservation.reservation(HEAD.id(), host(name)));
    }

    @Test
    void theHold_staysWithItsTicket_andEndsWithIt() {
        var first = poll(busy("h1", 0, 40), busy("h2", 0, 30), 10, HEAD, SMALL).host();
        var second = poll(first, busy("h2", 0, 60), 20, HEAD, SMALL).host();
        var ended = poll(second, busy("h2", 0, 60), 30, SMALL).host();

        assertThat(List.of(first.heldFor(HEAD.id()), second.heldFor(HEAD.id()))).containsOnly(true);
        assertThat(first.heldFor(SMALL.id())).isFalse();
        assertThat(ended.report().flatMap(Report::hold)).isEqualTo(Option.none());
    }

    @Test
    void anotherTicketsHold_takesTheHostOver() {
        var held = busy("h1", 0, 40).reserved(SMALL.id(), at(1)).reserved(HEAD.id(), at(5));

        assertThat(held.heldFor(SMALL.id())).isFalse();
        assertThat(held.heldFor(HEAD.id())).isTrue();
    }

    /// Two polls at the same moment read each other's host as not held, and both took it. The first by name stays, the other gives way at its next poll.
    @Test
    void ofTwoHostsHeldForOneTicket_theFirstByNameStays_andTheOtherHostIsFreed() {
        var h1 = busy("h1", 0, 40).reserved(HEAD.id(), at(1));
        var h2 = busy("h2", 0, 10).reserved(HEAD.id(), at(2));
        var answer = poll(h2, h1, 10, HEAD, SMALL);

        assertThat(answer.admission().reservations()).isEqualTo(onHost("h1"));
        assertThat(answer.admission().offers()).extracting(offer -> offer.id()).containsExactly(SMALL.id());
        assertThat(answer.host().report().flatMap(Report::hold)).isEqualTo(Option.none());
        assertThat(poll(h1, answer.host(), 11, HEAD, SMALL).admission().reservations()).isEqualTo(onHost("h1"));
    }

    /// A silent host keeps nobody waiting: the reservation goes to a host that polls, and when the silent one is back, one of the two is freed.
    @Test
    void aSilentHost_losesTheReservation_andOneOfTheTwoIsHeldWhenItIsBack() {
        var silent = busy("h1", 0, 40).reserved(HEAD.id(), at(1));
        var taken = poll(busy("h2", 90, 40), silent, 100, HEAD, SMALL);

        assertThat(taken.admission().reservations()).isEqualTo(onHost("h2"));

        var back = poll(silent, taken.host(), 105, HEAD, SMALL);

        assertThat(back.admission().reservations()).isEqualTo(onHost("h1"));
        assertThat(poll(taken.host(), back.host(), 106, HEAD, SMALL).host().report().flatMap(Report::hold)).isEqualTo(Option.none());
    }
}
