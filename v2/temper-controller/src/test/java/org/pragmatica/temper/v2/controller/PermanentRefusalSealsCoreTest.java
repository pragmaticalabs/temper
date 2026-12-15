package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #352: an offer the agent refuses for a reason no host or later poll can cure (`RefusalReason.permanent`: `no-run-deadline`,
/// `run-deadline-over-max`, `net-isolated-unsupported`) seals the ticket `REFUSED(<reason>)`, so `show` names the cause and no later
/// poll offers it. A reason that reads the host, the book or the agent's failure still returns the offer to `WAITING`.
class PermanentRefusalSealsCoreTest {
    private final Host h1 = active("h1", 10, 1, 0);
    private final Fleet fleet = Fleet.fleet(List.of(h1));
    private final Ticket offer = offered("t00000000001", "h1", 1, 1, 0);

    private Answered answer(Ticket row, String reason) {
        var body = poll(1, 10, 10, List.of(), List.of(), List.of(Refused.refused(id("t00000000001"), reason)), List.of());
        return (Answered) PollRound.round(h1, body, List.of(row), fleet, clock(0, 5));
    }

    @Test
    void everyPermanentReason_sealsRefusedWithItsNamedCause() {
        for (var reason : List.of("no-run-deadline", "run-deadline-over-max", "net-isolated-unsupported")) {
            var sealed = offer.refusedBy(host("h1"), 1, reason, at(5));

            assertThat(sealed.state()).as(reason).isInstanceOf(Sealed.class);
            assertThat(((Sealed) sealed.state()).verdict().text()).as(reason).isEqualTo("REFUSED(" + reason + ")");
        }
    }

    @Test
    void aSealedRefusal_isServedWithItsVerdictAndCause_andNotOfferedAgainByTheRound() {
        var round = answer(offer, "no-run-deadline");
        var row = round.changed().getFirst();

        assertThat(row.state()).isInstanceOf(Sealed.class);
        assertThat(((Sealed) row.state()).verdict()).isInstanceOf(Verdict.Refused.class);
        assertThat(round.admission().offers()).as("the offers of the round").isEmpty();
        assertThat(Alarms.list(List.of(row), fleet, org.pragmatica.lang.Option.none(), List.of(), clock(0, 10))).as("no live alarm for a sealed ticket").isEmpty();
    }

    @Test
    void everyTransientReason_returnsTheOfferToWaiting() {
        for (var reason : List.of("exclusive-needs-empty-book", "non-positive-budget", "budget-over-score-bound", "over-headroom", "id-in-book", "disk-low", "agent-failed", "an-unknown-spelling")) {
            var waiting = offer.refusedBy(host("h1"), 1, reason, at(5));

            assertThat(waiting.state()).as(reason).isEqualTo(Waiting.waitingAfterRefusal(reason, at(5)));
        }
    }
}
