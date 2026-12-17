package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #453 defect 2, ruling C-453-2: a RUNNING row whose `sealed_hash` is stated (the host sealed it and waits for the upload) is never lapsed by a clock; it leaves RUNNING
/// only by upload or by its host leaving (`retire`: `LOST(host-retired)`, the cause the controller already names for a host that is gone). Breaking input: a clock back in the
/// backstop predicate seals the stated row `LOST(host-unsealed)` at the old bound, however long its host keeps polling.
class HostGoneBackstopCoreTest {
    private static final long RUN_DEADLINE = 60;
    private static final long ACCEPTED = 10;
    private static final long BOUND = ACCEPTED + 600 + RUN_DEADLINE + Ticket.HOST_SEAL_GRACE.toSeconds();
    /// A day past the old bound: a host that keeps polling that long with its upload not yet landed.
    private static final long LONG_AFTER = BOUND + 86_400;

    private static Ticket running(boolean stated) {
        return Ticket.ticket(submission("t00000000001", spec(1, false, Option.some((int) RUN_DEADLINE)), 0, 1, 0, 3600, Option.none()),
                             1,
                             Running.running(host("h1"), 1, false, Option.some(at(ACCEPTED))))
                     .statedAs(stated);
    }

    @Test
    void aStatedRow_whoseHostKeepsPollingPastTheOldBound_isNotLost() {
        var row = running(true);
        var h1 = active("h1", 10, 1, LONG_AFTER);
        var round = (Answered) PollRound.round(h1, emptyPoll(1, 10, 10), List.of(row), Fleet.fleet(List.of(h1)), clock(0, LONG_AFTER));

        assertThat(round.changed()).isEmpty();
        assertThat(row.lapsed(clock(0, LONG_AFTER)).state()).isInstanceOf(Running.class);
        assertThat(row.overdue(clock(0, LONG_AFTER))).as("no clock reads it OVERDUE either").isFalse();
    }

    @Test
    void anUnstatedRow_atTheSameTime_isStillLostHostUnsealed() {
        var row = running(false);

        assertThat(row.lapsed(clock(0, LONG_AFTER)).state())
            .isEqualTo(sealedWith(Verdict.Lost.lost(LostReason.HOST_UNSEALED), at(LONG_AFTER), TicketCause.ORPHANED));
        assertThat(row.overdue(clock(0, LONG_AFTER))).isTrue();
    }

    @Test
    void aStatedRow_ofAHostThatIsRetired_isLostHostRetired() {
        var gone = running(true).retiredFrom(host("h1"), at(LONG_AFTER));

        assertThat(gone.state()).isEqualTo(sealedWith(Verdict.Lost.lost(LostReason.HOST_RETIRED), at(LONG_AFTER), TicketCause.ORPHANED));
    }

    /// The condition: the controller's slot accounting is the host's reported `free` (the agent's book leaves a sealed ticket out), never the count of RUNNING rows, so a stated row
    /// holds no slot: a poll reporting all the host's headroom free is offered the waiting ticket.
    @Test
    void aStatedRow_holdsNoSlotOfItsHost() {
        var h1 = active("h1", 10, 1, 20);
        var waiter = waiting("t00000000002", 5, 8);
        var round = (Answered) PollRound.round(h1, emptyPoll(1, 10, 10), List.of(running(true), waiter), Fleet.fleet(List.of(h1)), clock(0, 20));

        assertThat(round.changed()).hasSize(1);
        assertThat(round.changed().getFirst().state()).isInstanceOf(Offered.class);
    }
}
