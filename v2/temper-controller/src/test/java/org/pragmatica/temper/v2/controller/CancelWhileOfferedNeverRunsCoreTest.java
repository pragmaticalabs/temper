package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ControllerError.LaneMismatch;
import org.pragmatica.temper.v2.controller.ControllerError.TicketAlreadySealed;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 4 "Offers are revocable" (S3.md). Breaking input: cancel while `OFFERED` with the agent's accept in flight: the row
/// seals `CANCELLED` at once, and the accept that arrives after it changes nothing, so the ticket never runs. `RUNNING` only
/// sets `cancel_requested`; a sealed ticket has no cancel row. The Terra IT `CancelWhileOfferedNeverRunsTest` is a later lane's.
class CancelWhileOfferedNeverRunsCoreTest {
    @Test
    void cancelWhileOffered_sealsCancelled_andTheLateAcceptChangesNothing() {
        var cancelled = offered("t00000000001", "h1", 1, 1, 0).cancelledByRole(at(3)).unwrap();

        assertThat(cancelled.state()).isEqualTo(sealedWith(Verdict.Cancelled.cancelled(), at(3), TicketCause.CANCELLED));
        assertThat(cancelled.accepted(host("h1"), 1, 1, at(0))).isEqualTo(cancelled);
    }

    @Test
    void cancelWhileWaiting_sealsCancelled() {
        assertThat(waiting("t00000000001", 0, 1).cancelledByRole(at(3)).unwrap().state())
            .isEqualTo(sealedWith(Verdict.Cancelled.cancelled(), at(3), TicketCause.CANCELLED));
    }

    @Test
    void cancelWhileRunning_setsTheFlagOnly_andTheAnswerListsTheIdInCancels() {
        var running = running("t00000000001", "h1", 1);
        var flagged = running.cancelledByRole(at(3)).unwrap();

        assertThat(flagged.state()).isEqualTo(Running.running(host("h1"), 1, true, Option.some(at(0))));
        assertThat(Statement.stated(host("h1"), 1, List.of(), List.of(id("t00000000001")), List.of(flagged), List.of(flagged))
                            .cancels()).containsExactly(id("t00000000001"));
    }

    @Test
    void cancelOfASealedTicket_hasNoRow() {
        var sealed = waiting("t00000000001", 0, 1).cancelledByRole(at(3)).unwrap();

        assertThat(failureOf(sealed.cancelledByRole(at(4)))).isInstanceOf(TicketAlreadySealed.class);
    }

    @Test
    void cancelledBy_theTicketsOwnLane_cancelsLikeTheRoleVariant() {
        var row = offered("t00000000001", "h1", 1, 1, 0);

        assertThat(row.cancelledBy("lane-a", "lane-a", at(3)).unwrap()).isEqualTo(row.cancelledByRole(at(3)).unwrap());
    }

    @Test
    void cancelledBy_anotherLane_isRefused_andTheRowIsUnchanged() {
        var row = offered("t00000000001", "h1", 1, 1, 0);

        assertThat(failureOf(row.cancelledBy("lane-b", "lane-a", at(3)))).isInstanceOf(LaneMismatch.class);
        assertThat(row.state()).isEqualTo(offered("t00000000001", "h1", 1, 1, 0).state());
    }

    @Test
    void cancelledBy_anotherLane_ofAWaitingOrRunningTicket_isRefused() {
        assertThat(failureOf(waiting("t00000000001", 0, 1).cancelledBy("lane-b", "lane-a", at(3)))).isInstanceOf(LaneMismatch.class);
        assertThat(failureOf(running("t00000000001", "h1", 1).cancelledBy("lane-b", "lane-a", at(3)))).isInstanceOf(LaneMismatch.class);
    }
}
