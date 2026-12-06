package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// C-POLL-ISOLATE-A: an offer the agent refuses `agent-failed` (a step for the id failed on the agent) is never sealed REFUSED: the row goes back to
/// `WAITING` (`Ticket.refusedBy`, from PollRound's `refusalApplied`), is offered again on the next poll, and the `offer-refused` alarm carries the
/// agent's reason, so the operator reads why. The first test is a PIN of the refusal path, which was already right (the old controller passes it once it
/// asserts what the round does: the refused row is `WAITING` and the same round's admission offers it again, `ssd-r5`'s first red was this test's own
/// wrong expectation of the round's end state); the alarm's text is the new behaviour (red at the old controller: the alarm named only the id).
class AgentFailedRefusalWaitsAndAlarmsCoreTest {
    private final Host h1 = active("h1", 10, 1, 0);
    private final Fleet fleet = Fleet.fleet(List.of(h1));
    private final Ticket offer = offered("t00000000001", "h1", 1, 1, 0);

    private Answered answer(Ticket row, List<Refused> refused, long nowAfterT0) {
        var body = poll(1, 10, 10, List.of(), List.of(), refused, List.of());
        return (Answered) PollRound.round(h1, body, List.of(row), fleet, clock(0, nowAfterT0));
    }

    @Test
    void aTicketRefusedAgentFailed_isWaiting_neverSealed_andOfferedAgainInTheSameRound() {
        var refusal = Refused.refused(id("t00000000001"), "agent-failed");
        var waiting = offer.refusedBy(host("h1"), 1, "agent-failed");
        var round = answer(offer, List.of(refusal), 5);

        assertThat(waiting.state()).as("the row after the refusal").isEqualTo(Waiting.waitingAfterRefusal("agent-failed"));
        assertThat(round.changed()).hasSize(1);
        assertThat(round.changed().getFirst().state()).as("the row after the round: WAITING, then offered again by the admission").isInstanceOf(Offered.class);
        assertThat(round.admission().offers()).as("the offers of the round").hasSize(1);
    }

    @Test
    void theAlarmOfAnAgentFailedRefusal_carriesTheAgentsReason() {
        var waiting = Ticket.ticket(Fixtures.submission("t00000000001", 0, 1, 0, 3600), 1, Waiting.waitingAfterRefusal("agent-failed"));
        var alarms = Alarms.list(List.of(waiting), fleet, Option.none(), List.of(), clock(0, 10)).stream().map(Alarm::text).toList();

        assertThat(alarms).hasSize(1);
        assertThat(alarms.getFirst()).contains("offer-refused").contains("t00000000001").contains("agent-failed");
    }

    /// C-SSTART-RATCHET A4: a source the agent cannot prepare is refused under one of nine spellings; each is the agent's, so the row is WAITING (offered again,
    /// never sealed) and the alarm carries the reason; a spec refusal (`over-headroom`) names the id alone.
    @Test
    void aSourceRefusal_isWaiting_offeredAgain_andItsAlarmCarriesTheReason_whileASpecRefusalDoesNot() {
        var sourceReasons = List.of(RefusalReason.values()).stream().filter(RefusalReason::agentSide).filter(reason -> reason != RefusalReason.AGENT_FAILED).toList();

        assertThat(sourceReasons).hasSize(9);
        for (var reason : sourceReasons) {
            var round = answer(offer, List.of(Refused.refused(id("t00000000001"), reason.text())), 5);
            var waiting = Ticket.ticket(Fixtures.submission("t00000000001", 0, 1, 0, 3600), 1, Waiting.waitingAfterRefusal(reason.text()));
            var alarms = Alarms.list(List.of(waiting), fleet, Option.none(), List.of(), clock(0, 10)).stream().map(Alarm::text).toList();

            assertThat(round.changed().getFirst().state()).as("the row after a " + reason.text() + " refusal").isInstanceOf(Offered.class);
            assertThat(alarms).as("the alarm of " + reason.text()).hasSize(1);
            assertThat(alarms.getFirst()).contains("offer-refused").contains("t00000000001: " + reason.text());
        }
        var spec = Ticket.ticket(Fixtures.submission("t00000000001", 0, 1, 0, 3600), 1, Waiting.waitingAfterRefusal("over-headroom"));

        assertThat(Alarms.list(List.of(spec), fleet, Option.none(), List.of(), clock(0, 10)).stream().map(Alarm::text).toList().getFirst()).doesNotContain("over-headroom");
    }
}
