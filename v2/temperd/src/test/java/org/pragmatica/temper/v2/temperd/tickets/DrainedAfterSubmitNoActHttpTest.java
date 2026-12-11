package org.pragmatica.temper.v2.temperd.tickets;

import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.AGENT_KEY;

/// S3.md, "A head that fits no host reserves nothing (F14)", breaking input "all hosts drained after submit" (S-1: no act): a
/// ticket is admitted while the host is `ACTIVE`, then the only host is drained. The ticket stays `WAITING` (the controller does
/// not cancel, seal or fail it), no offer is made at the host's polls, and nothing answers an error. Undraining the host makes the
/// very same ticket offerable again, so the refusal to offer is the drain's and not a lost row.
/// The key named `agent-host` of the harness makes the host `agent-host` (a key named `agent` is refused at the poll, CTO 2026-12-10).
class DrainedAfterSubmitNoActHttpTest extends SubmitTestBase {
    @Test
    void ticket_stays_nothingIsOffered_andNoErrorIsAnswered() throws Exception {
        host("agent-host", "ACTIVE", 8, "now()");
        var submitted = submit(raw(4));
        var id = idOf(submitted);

        harness.executeInSchema("UPDATE hosts SET state = 'DRAINING' WHERE name = 'agent-host'");
        var drained = poll();

        assertThat(submitted.statusCode()).as(submitted.body()).isEqualTo(200);
        assertThat(drained.statusCode()).as(drained.body()).isEqualTo(200);
        assertThat(answer(drained).offers()).isEmpty();
        assertThat(harness.queryString("SELECT state FROM tickets WHERE id = '" + id + "'")).isEqualTo("WAITING");
        assertThat(tickets()).isEqualTo(1);

        harness.executeInSchema("UPDATE hosts SET state = 'ACTIVE' WHERE name = 'agent-host'");
        assertThat(answer(poll()).offers()).extracting(offer -> offer.id().value()).containsExactly(id);
    }

    private HttpResponse<String> poll() throws Exception {
        var free = 8 * GIB;
        var body = new PollBody(1, "v1", "terms", free, free, 0, 0, 0, Partitions.partitions(0, 0, 0), List.of(), List.of(), List.of(),
                                List.of(), List.of(), List.of());

        return harness.postJson("/agent/v1/poll", AGENT_KEY, ProtocolJson.mapper().writeAsString(body).unwrap());
    }

    private static AnswerBody answer(HttpResponse<String> response) {
        return ProtocolJson.mapper().readString(response.body(), AnswerBody.class).unwrap();
    }
}
