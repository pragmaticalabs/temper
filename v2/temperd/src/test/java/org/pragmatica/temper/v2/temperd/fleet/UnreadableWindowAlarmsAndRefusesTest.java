package org.pragmatica.temper.v2.temperd.fleet;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.Alarms;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S2-ALARM-INTEG (CTO, 2026-12-03): the agent's `WindowReader.close` fails `Unreadable` when the kernel journal cannot be read and
/// "the caller alarms"; on the wire that is the name `window-unreadable` in the poll's `local_alarms[]` (MARKED GUESS: the poll has no
/// other field). The integration fed here is that poll: the host shows the alarm in `GET /api/v1/alarms` AND is refused the waiting
/// ticket (no offer, row stays `WAITING`); the next poll without the name closes the alarm and the host is offered the ticket again.
class UnreadableWindowAlarmsAndRefusesTest extends FleetTestBase {
    private List<String> offeredTo(String host, List<String> alarms) throws Exception {
        var response = poll(host, pollWith(1000, alarms));

        assertThat(response.statusCode()).isEqualTo(200);

        return ProtocolJson.mapper().readString(response.body(), AnswerBody.class).unwrap()
                           .offers()
                           .stream()
                           .map(offer -> offer.id().value())
                           .toList();
    }

    @Test
    void aPollListingAnUnreadableWindow_opensTheAlarm_andRefusesTheHostAnOffer() throws Exception {
        insertHost(HOST_B, 5, 1000);
        insertTicket("t00000000001", 10, 10, Waiting.waiting());

        assertThat(offeredTo(HOST_B, List.of(Alarms.WINDOW_UNREADABLE))).isEmpty();

        assertThat(alarmIds()).containsExactly("window-unreadable(host-b)");
        assertThat(query("SELECT state FROM tickets WHERE id = 't00000000001'")).isEqualTo("WAITING");
        assertThat(host(HOST_B).path("local_alarms").get(0).asString()).isEqualTo("window-unreadable");
    }

    @Test
    void theNextPollWithoutIt_closesTheAlarm_andOffersAgain() throws Exception {
        insertHost(HOST_B, 5, 1000);
        insertTicket("t00000000001", 10, 10, Waiting.waiting());
        assertThat(offeredTo(HOST_B, List.of(Alarms.WINDOW_UNREADABLE))).isEmpty();

        assertThat(offeredTo(HOST_B, List.of())).containsExactly("t00000000001");

        assertThat(alarmIds()).isEmpty();
    }

    @Test
    void anotherHostWithAReadableWindow_isStillOffered() throws Exception {
        insertHost(HOST_A, 5, 1000);
        insertHost(HOST_B, 5, 1000);
        insertTicket("t00000000001", 10, 10, Waiting.waiting());
        assertThat(offeredTo(HOST_B, List.of(Alarms.WINDOW_UNREADABLE))).isEmpty();

        assertThat(offeredTo(HOST_A, List.of())).containsExactly("t00000000001");
    }
}
