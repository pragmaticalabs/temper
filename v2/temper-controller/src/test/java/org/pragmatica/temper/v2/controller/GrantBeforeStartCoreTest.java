package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// Row 1 (S3.md), the agent killed between `accepted[]` and the answer: on restart it re-lists, so the CAS is applied again.
/// Breaking input: the same `accepted[]` twice. The row is `RUNNING` once, the second poll writes nothing and states the id
/// in `running[]` again. The Terra IT `GrantBeforeStartTest` is a later lane's.
class GrantBeforeStartCoreTest {
    private final Host h1 = active("h1", 10, 1, 0);
    private final Fleet fleet = Fleet.fleet(List.of(h1));
    private final Ticket offer = offered("t00000000001", "h1", 1, 1, 0);

    private Answered answer(Ticket row, long nowAfterT0) {
        var body = poll(1, 10, 10, List.of(Accepted.accepted(id("t00000000001"), 1)), List.of(), List.of(), List.of());
        return (Answered) PollRound.round(h1, body, List.of(row), fleet, clock(0, nowAfterT0));
    }

    @Test
    void theFirstAccepted_turnsTheRowRunning_andStatesTheId() {
        var first = answer(offer, 5);

        assertThat(first.changed()).containsExactly(offer.accepted(host("h1"), 1, 1, at(5)));
        assertThat(first.statement().running()).containsExactly(id("t00000000001"));
        assertThat(first.statement().revoked()).isEmpty();
    }

    @Test
    void theSameAcceptedAgain_writesNothing_andStillStatesRunning() {
        var running = answer(offer, 5).changed().getFirst();
        var again = answer(running, 10);

        assertThat(again.changed()).isEmpty();
        assertThat(again.statement().running()).containsExactly(id("t00000000001"));
        assertThat(running.state()).isEqualTo(Running.running(host("h1"), 1, false, Option.some(at(5))));
        assertThat(again.admission().offers()).isEmpty();
    }
}
