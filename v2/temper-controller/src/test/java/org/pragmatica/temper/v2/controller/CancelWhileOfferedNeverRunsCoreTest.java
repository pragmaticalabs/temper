package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.ControllerError.TicketAlreadySealed;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 4 "Offers are revocable" (S3.md). Breaking input: cancel while `OFFERED` with the agent's accept in flight: the row
/// seals `CANCELLED` at once, and the accept that arrives after it changes nothing, so the ticket never runs. `RUNNING` only
/// sets `cancel_requested`; a sealed ticket has no cancel row. The Terra IT `CancelWhileOfferedNeverRunsTest` is a later lane's.
class CancelWhileOfferedNeverRunsCoreTest {
    @Test
    void cancelWhileOffered_sealsCancelled_andTheLateAcceptChangesNothing() {
        var cancelled = offered("t1", "h1", 1, 1, 0).cancelled(at(3)).unwrap();

        assertThat(cancelled.state()).isEqualTo(Sealed.sealed(Verdict.Cancelled.cancelled(), at(3)));
        assertThat(cancelled.accepted(host("h1"), 1, 1)).isEqualTo(cancelled);
    }

    @Test
    void cancelWhileWaiting_sealsCancelled() {
        assertThat(waiting("t1", 0, 1).cancelled(at(3)).unwrap().state())
            .isEqualTo(Sealed.sealed(Verdict.Cancelled.cancelled(), at(3)));
    }

    @Test
    void cancelWhileRunning_setsTheFlagOnly_andTheAnswerListsTheIdInCancels() {
        var running = running("t1", "h1", 1);
        var flagged = running.cancelled(at(3)).unwrap();

        assertThat(flagged.state()).isEqualTo(Running.running(host("h1"), 1, true));
        assertThat(Statement.stated(host("h1"), 1, List.of(), List.of(id("t1")), List.of(flagged), List.of(flagged))
                            .cancels()).containsExactly(id("t1"));
    }

    @Test
    void cancelOfASealedTicket_hasNoRow() {
        var sealed = waiting("t1", 0, 1).cancelled(at(3)).unwrap();

        assertThat(failureOf(sealed.cancelled(at(4)))).isInstanceOf(TicketAlreadySealed.class);
    }
}
