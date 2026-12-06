package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// C-POLL-ISOLATE-A: an offer the agent refuses `agent-failed` (a step for the id failed on the agent) is never sealed REFUSED: the row goes back to
/// `WAITING` (`Ticket.refusedBy`, from PollRound's `refusalApplied`), is offered again on the next poll, and the `offer-refused` alarm carries the
/// agent's reason, so the operator reads why. The first two assertions pass on the old controller (PIN: the refusal path already did that);
/// the alarm's text is the new behaviour (red at the old controller: the alarm named only the id).
class AgentFailedRefusalWaitsAndAlarmsCoreTest {
    private final Host h1 = active("h1", 10, 1, 0);
    private final Fleet fleet = Fleet.fleet(List.of(h1));
    private final Ticket offer = offered("t00000000001", "h1", 1, 1, 0);

    private Answered answer(Ticket row, List<Refused> refused, long nowAfterT0) {
        var body = poll(1, 10, 10, List.of(), List.of(), refused, List.of());
        return (Answered) PollRound.round(h1, body, List.of(row), fleet, clock(0, nowAfterT0));
    }

    @Test
    void aTicketRefusedAgentFailed_isWaitingAgain_andOfferedAgainOnTheNextPoll() {
        var refusal = Refused.refused(id("t00000000001"), "agent-failed");
        var first = answer(offer, List.of(refusal), 5);
        var waiting = first.changed().getFirst();

        assertThat(waiting.state()).isEqualTo(Waiting.waitingAfterRefusal("agent-failed"));
        assertThat(answer(waiting, List.of(), 10).admission().offers()).as("the offers of the next poll").hasSize(1);
    }

    @Test
    void theAlarmOfAnAgentFailedRefusal_carriesTheAgentsReason() {
        var waiting = Ticket.ticket(Fixtures.submission("t00000000001", 0, 1, 0, 3600), 1, Waiting.waitingAfterRefusal("agent-failed"));
        var alarms = Alarms.list(List.of(waiting), fleet, Option.none(), List.of(), clock(0, 10)).stream().map(Alarm::text).toList();

        assertThat(alarms).hasSize(1);
        assertThat(alarms.getFirst()).contains("offer-refused").contains("t00000000001").contains("agent-failed");
    }
}
