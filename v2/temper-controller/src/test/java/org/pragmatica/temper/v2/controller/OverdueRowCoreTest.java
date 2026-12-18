package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #329, CTO ruling on the backstop: a READ never writes and never seals. A RUNNING row past its bound (since + `SealBound.PREPARE` + run deadline + `Ticket.HOST_SEAL_GRACE`)
/// reads `OVERDUE(host-silent)`: a derived, non-terminal state (a late upload from its host still ends it INGESTED). The `LOST(host-unsealed)` is written by the transactions that
/// touch the row (`lapsed`: a poll of its host; `cancel`), never by a read. Breaking input: a read path that seals (the row would read terminal and a late record would meet a seal
/// nobody wrote), or a cancel that fails on the lapse and rolls it back.
class OverdueRowCoreTest {
    private static final long RUN_DEADLINE = 60;
    private static final long ACCEPTED = 10;
    private static final long BOUND = ACCEPTED + 600 + RUN_DEADLINE + Ticket.HOST_SEAL_GRACE.toSeconds();

    private static Ticket running() {
        return Ticket.ticket(submission("t00000000001", spec(1, false, Option.some((int) RUN_DEADLINE)), 0, 1, 0, 3600, Option.none()),
                             1,
                             Running.running(host("h1"), 1, false, Option.some(at(ACCEPTED))));
    }

    private static Fleet fleet(long now) {
        return Fleet.fleet(List.of(active("h1", 10, 1, now)));
    }

    @Test
    void aRead_pastTheBound_isOverdue_andNotSealed() {
        var clock = clock(0, BOUND + 1);
        var row = running().viewed(clock);

        assertThat(row.state()).as("a read never seals").isInstanceOf(Running.class);
        assertThat(row.overdue(clock)).isTrue();
        assertThat(Reading.served(row, Option.none(), fleet(BOUND + 1), clock).unwrap().verdict()).isEqualTo(Option.<Verdict> some(Verdict.Overdue.overdue()));
        assertThat(HostSilence.displayState(row, fleet(BOUND + 1), clock)).isEqualTo("OVERDUE(host-silent)");
    }

    @Test
    void aRead_insideTheBound_isNotOverdue() {
        var clock = clock(0, BOUND);
        var row = running().viewed(clock);

        assertThat(row.overdue(clock)).isFalse();
        assertThat(HostSilence.displayState(row, fleet(BOUND), clock)).doesNotContain("OVERDUE");
    }

    @Test
    void theWritePath_sealsTheOverdueRowLostHostUnsealed() {
        var clock = clock(0, BOUND + 1);

        assertThat(running().lapsed(clock).state()).isEqualTo(sealedWith(Verdict.Lost.lost(LostReason.HOST_UNSEALED), at(BOUND + 1), TicketCause.ORPHANED));
    }

    @Test
    void aCancel_ofAnOverdueRow_isTheWrittenLapse_notAFailure() {
        var clock = clock(0, BOUND + 1);
        var result = running().lapsedThenCancelledByRole(clock);

        assertThat(result.isSuccess()).as("the cancel finds the row lapsed and returns the lapse to be written").isTrue();
        assertThat(result.unwrap().state()).isEqualTo(sealedWith(Verdict.Lost.lost(LostReason.HOST_UNSEALED), at(BOUND + 1), TicketCause.ORPHANED));
    }

    @Test
    void aCancel_insideTheBound_setsTheFlagAsBefore() {
        var result = running().lapsedThenCancelledByRole(clock(0, BOUND));

        assertThat(result.unwrap().cancelRequested()).isTrue();
    }
}
