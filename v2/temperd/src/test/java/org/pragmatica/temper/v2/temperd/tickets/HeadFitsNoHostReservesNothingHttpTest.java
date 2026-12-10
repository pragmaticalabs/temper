package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.AGENT_KEY;

/// F14 and AD4 through HTTP, against a real PostgreSQL (S3.md `HeadFitsNoHostReservesNothingTest`; the core's own is
/// `HeadFitsNoHostReservesNothingCoreTest`). Breaking input: `--mem` above every `H_nominal`. The head that fits no host is
/// refused at submit and leaves no row, so no host is held for it: a ticket that fits, submitted after it, is offered to the
/// host at its very next poll (a reservation for the head would have kept the host for it and offered nothing).
/// The key named `agent-host` of the harness makes the host `agent-host` (a key named `agent` is refused at the poll, CTO 2026-12-10).
class HeadFitsNoHostReservesNothingHttpTest extends SubmitTestBase {
    @Test
    void poll_afterARefusedHeadAndAFittingTicket_offersTheFittingTicket() throws Exception {
        host("agent-host", "ACTIVE", 8, "now()");

        var head = submit(raw(16));
        var fitting = submit(raw(4));
        var answer = poll(8 * GIB);

        assertThat(head.statusCode()).as(head.body()).isEqualTo(422);
        assertThat(fitting.statusCode()).as(fitting.body()).isEqualTo(200);
        assertThat(tickets()).isEqualTo(1);
        assertThat(answer.offers()).extracting(offer -> offer.id().value()).containsExactly(idOf(fitting));
        assertThat(harness.queryString("SELECT count(*) FROM tickets WHERE id <> '" + idOf(fitting) + "'")).isEqualTo("0");
    }

    private AnswerBody poll(long free) throws Exception {
        var body = new PollBody(1, "v1", "terms", free, free, 0, 0, 0, Partitions.partitions(0, 0, 0), List.of(), List.of(), List.of(),
                                List.of(), List.of(), List.of());
        var response = harness.postJson("/agent/v1/poll", AGENT_KEY, ProtocolJson.mapper().writeAsString(body).unwrap());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);

        return ProtocolJson.mapper().readString(response.body(), AnswerBody.class).unwrap();
    }
}
