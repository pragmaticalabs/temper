package org.pragmatica.temper.v2.temperd.fleet;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 Invariant B, "Each reader of host silence has one row" (offers and reservation), breaking input "an offer or a reservation on
/// a `STALE` host". Host `host-a` has 900 free of H_nominal 1000, `host-b` has 50 free of 1000; the head ticket (950) fits neither,
/// and a small one (1) queues behind it. With `host-a` live, the head reserves it (most free), so `host-b` is offered the small
/// ticket. With `host-a` STALE (no poll for more than `T`) the head cannot reserve it: the reservation falls on `host-b`, the only
/// offerable host, and `host-b` is offered nothing. The control polls leave `host-a` live, by a recent poll and by a controller
/// that started less than `T` ago (a restart), and then `host-b` is offered the small ticket.
class StaleHostGetsNoOfferHttpTest extends FleetTestBase {
    private void queue() throws Exception {
        insertTicket("head00000000", 950, 100, Waiting.waiting());
        insertTicket("small0000000", 1, 10, Waiting.waiting());
    }

    private List<String> offeredToB() throws Exception {
        var response = poll(HOST_B, pollWith(50, List.of()));

        assertThat(response.statusCode()).isEqualTo(200);

        return ProtocolJson.mapper().readString(response.body(), AnswerBody.class).unwrap()
                           .offers()
                           .stream()
                           .map(offer -> offer.id().value())
                           .toList();
    }

    @Test
    void aStaleHost_isNotReserved_soTheReservationFallsOnTheOnlyOfferableHost() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 300, 900);
        insertHost(HOST_B, 5, 50);
        queue();

        assertThat(offeredToB()).isEmpty();
        assertThat(query("SELECT state FROM tickets WHERE id = 'small0000000'")).isEqualTo("WAITING");
    }

    @Test
    void aLiveHost_isReserved_soTheOtherHostIsOfferedTheSmallTicket() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 5, 900);
        insertHost(HOST_B, 5, 50);
        queue();

        assertThat(offeredToB()).containsExactly("small0000000");
    }

    @Test
    void aHostSilentOnlyAcrossAControllerRestart_isNotStale_andIsReserved() throws Exception {
        controllerStartedAgo(10);
        insertHost(HOST_A, 300, 900);
        insertHost(HOST_B, 5, 50);
        queue();

        assertThat(offeredToB()).containsExactly("small0000000");
    }
}
