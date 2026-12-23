package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #329, the controller's backstop: a RUNNING row whose host never seals it (the host is gone, its agent cannot seal, its record never reaches the upload) must
/// still end. Past its accept time plus the run deadline plus `Ticket.HOST_SEAL_GRACE` (the bound, inclusive: the row flips only after it) the row is sealed
/// `LOST(host-unsealed)` at any poll or read, or `CANCELLED` when its cancel was requested (#563: a cancelled ticket is never booked again). Breaking input: removing the lapse leaves the row RUNNING forever, whatever the clock says.
class HostUnsealedBackstopCoreTest {
    private static final long RUN_DEADLINE = 60;
    private static final long ACCEPTED = 10;
    /// RuntimeMaxSec counts from the unit's start, after the accept, grant and the workspace preparation (at most 10 minutes: `AgentSeams.PREPARE_DEADLINE`, the sum of the git and the
    /// fetch bounds), so a healthy job that prepared slowly ends as late as accept + preparation + run deadline; the grace counts from there.
    private static final long PREPARE = 600;
    private static final long BOUND = ACCEPTED + PREPARE + RUN_DEADLINE + Ticket.HOST_SEAL_GRACE.toSeconds();

    private static Ticket running(Option<Integer> runDeadline, boolean cancelRequested, Option<Long> acceptedAfterT0) {
        return Ticket.ticket(submission("t00000000001", spec(1, false, runDeadline), 0, 1, 0, 3600, Option.none()),
                             1,
                             Running.running(host("h1"), 1, cancelRequested, acceptedAfterT0.map(Fixtures::at)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRunningRow_pastTheRunDeadlinePlusTheGrace_sealsLostHostUnsealed_orCancelledAfterACancel(boolean cancelRequested) {
        var row = running(Option.some((int) RUN_DEADLINE), cancelRequested, Option.some(ACCEPTED));

        assertThat(row.lapsed(clock(0, BOUND)).state()).isInstanceOf(Running.class);
        assertThat(row.lapsed(clock(0, BOUND + 1)).state())
            .isEqualTo(Sealed.sealed(cancelRequested ? Verdict.Cancelled.cancelled() : Verdict.Lost.lost(LostReason.HOST_UNSEALED), at(BOUND + 1)));
    }

    @Test
    void aJobThatPreparedForTheLongestAndRanToItsDeadline_isNotSealedWhileItsHostSealsAndUploads() {
        var row = running(Option.some((int) RUN_DEADLINE), false, Option.some(ACCEPTED));
        var endsAt = ACCEPTED + PREPARE + RUN_DEADLINE;

        assertThat(row.lapsed(clock(0, endsAt + Ticket.HOST_SEAL_GRACE.toSeconds() / 2)).state()).isInstanceOf(Running.class);
    }

    @Test
    void aRowStoredBeforeSinceExisted_hasNoBoundToRead_andStaysRunning() {
        var row = running(Option.some((int) RUN_DEADLINE), false, Option.none());

        assertThat(row.lapsed(clock(0, 999_999))).isEqualTo(row);
    }

    @Test
    void aSpecWithoutARunDeadline_hasNoBoundToRead_andStaysRunning() {
        var row = running(Option.none(), false, Option.some(ACCEPTED));

        assertThat(row.lapsed(clock(0, 999_999))).isEqualTo(row);
    }

    @Test
    void aPoll_ofTheHostThatNeverSealed_writesTheLostRow() {
        var h1 = active("h1", 10, 1, BOUND + 1);
        var row = running(Option.some((int) RUN_DEADLINE), false, Option.some(ACCEPTED));
        var round = (Answered) PollRound.round(h1, emptyPoll(1, 10, 10), List.of(row), Fleet.fleet(List.of(h1)), clock(0, BOUND + 1));

        assertThat(round.changed()).hasSize(1);
        assertThat(round.changed().getFirst().state())
            .isEqualTo(Sealed.sealed(Verdict.Lost.lost(LostReason.HOST_UNSEALED), at(BOUND + 1)));
    }
}
