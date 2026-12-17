package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #329, the backstop for a RUNNING row stored before `since` existed (no `at` in its stored detail): the first poll of its host that reads it sets `since` to that
/// poll's time and writes the row, so the bound is durable (a controller restart does not reset it). From then the row is sealed `LOST(host-unsealed)` past
/// first-seen + the longest preparation (`PREPARE`) + run deadline + `Ticket.HOST_SEAL_GRACE`, and not before. Breaking input: a first-seen kept in memory, or never set, leaves the old row RUNNING forever.
class FirstSeenBackstopCoreTest {
    private static final long RUN_DEADLINE = 60;
    private static final long FIRST_SEEN = 100;
    private static final long PREPARE = 600;
    private static final long BOUND = FIRST_SEEN + PREPARE + RUN_DEADLINE + Ticket.HOST_SEAL_GRACE.toSeconds();

    private static Ticket oldFormatRunning() {
        return Ticket.ticket(submission("t00000000001", spec(1, false, Option.some((int) RUN_DEADLINE)), 0, 1, 0, 3600, Option.none()),
                             1,
                             Running.running(host("h1"), 1, false, Option.none()));
    }

    private static Answered poll(Ticket row, long now) {
        var h1 = active("h1", 10, 1, now);

        return (Answered) PollRound.round(h1, emptyPoll(1, 10, 10), List.of(row), Fleet.fleet(List.of(h1)), clock(0, now));
    }

    @Test
    void theFirstPoll_thatReadsAnOldFormatRow_writesItsFirstSeenAsSince() {
        var round = poll(oldFormatRunning(), FIRST_SEEN);

        assertThat(round.changed()).hasSize(1);
        assertThat(round.changed().getFirst().state()).isEqualTo(Running.running(host("h1"), 1, false, Option.some(at(FIRST_SEEN))));
    }

    @Test
    void aLaterPoll_keepsTheStoredFirstSeen_andSealsOnlyPastTheBound() {
        var written = poll(oldFormatRunning(), FIRST_SEEN).changed();

        assertThat(written).hasSize(1);
        assertThat(poll(written.getFirst(), BOUND).changed()).isEmpty();
        assertThat(poll(written.getFirst(), BOUND + 1).changed()).extracting(Ticket::state)
                                                                 .containsExactly(sealedWith(Verdict.Lost.lost(LostReason.HOST_UNSEALED), at(BOUND + 1), TicketCause.ORPHANED));
    }

    @Test
    void anOldFormatRow_isNotSealedAtItsFirstPoll_whateverTheClockSays() {
        var round = poll(oldFormatRunning(), BOUND + 500);

        assertThat(round.changed()).extracting(Ticket::state).hasSize(1).allMatch(state -> state instanceof Running);
    }
}
