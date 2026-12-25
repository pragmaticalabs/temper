package org.pragmatica.temper.v2.temperd.fleet;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;

import static org.assertj.core.api.Assertions.assertThat;

/// C-CG (CTO ruling 2026-12-10), the bigboy defect seen from the controller: an agent whose cgroup read fails used to send no poll, so
/// `GET /api/v1/hosts` stayed `[]` and every submit was refused. Liveness is not capacity: the first poll lists `headroom-unknown` with `h = 0`, and the host is
/// LISTED (state `DRAINING`, as every new host (temper#603), the alarm on it and in `GET /api/v1/alarms`), is offered nothing, and its `H_nominal` is not frozen at that 0: the next poll that
/// knows the headroom sets it, and once the host is opened the same ticket is offered.
class HeadroomUnknownHostListedWithNoCapacityHttpTest extends FleetTestBase {
    private static PollBody poll(long epoch, long h, List<String> alarms) {
        return new PollBody(epoch, "v1", "terms", h, h, 0, 0, 0, Partitions.partitions(0, 0, 0),
                            List.of(), List.of(), List.of(), List.of(), List.of(), alarms);
    }

    private List<String> offered(String host, PollBody body) throws Exception {
        var response = poll(host, body);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);

        return ProtocolJson.mapper().readString(response.body(), AnswerBody.class).unwrap()
                           .offers()
                           .stream()
                           .map(offer -> offer.id().value())
                           .toList();
    }

    @Test
    void aFirstPollWithUnknownHeadroom_listsTheHost_placesNothing_andDoesNotFreezeHNominal() throws Exception {
        controllerStartedAgo(3600);
        insertTicket("t00000000001", 10, 10, Waiting.waiting());

        assertThat(hosts().size()).as("no host before its first poll").isZero();
        assertThat(offered(HOST_A, poll(0, 0, List.of("headroom-unknown", "headroom read failed: No such host file: x")))).isEmpty();

        assertThat(host(HOST_A).path("state").asString()).isEqualTo("DRAINING");
        assertThat(host(HOST_A).path("local_alarms").toString()).contains("headroom-unknown");
        assertThat(alarmIds()).contains("headroom-unknown(host-a)");
        assertThat(query("SELECT state FROM tickets WHERE id = 't00000000001'")).isEqualTo("WAITING");
        assertThat(query("SELECT h_nominal FROM hosts WHERE name = 'host-a'")).isEqualTo("0");

        assertThat(offered(HOST_A, poll(1, 1000, List.of()))).as("a new host is closed until it is opened").isEmpty();
        assertThat(query("SELECT h_nominal FROM hosts WHERE name = 'host-a'")).as("set by the first poll that knows it").isEqualTo("1000");
        assertThat(alarmIds()).doesNotContain("headroom-unknown(host-a)");

        sql("UPDATE hosts SET state = 'ACTIVE' WHERE name = 'host-a'");

        assertThat(offered(HOST_A, poll(1, 1000, List.of()))).containsExactly("t00000000001");
    }

    @Test
    void anUnknownPollOfAHostWithItsNominalSet_keepsTheNominal_andPlacesNothing() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 5, 1000);
        insertTicket("t00000000001", 10, 10, Waiting.waiting());

        assertThat(offered(HOST_A, poll(1, 0, List.of("headroom-unknown")))).isEmpty();

        assertThat(query("SELECT h_nominal FROM hosts WHERE name = 'host-a'")).isEqualTo("1000");
        assertThat(query("SELECT state FROM tickets WHERE id = 't00000000001'")).isEqualTo("WAITING");
    }
}
