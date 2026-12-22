package org.pragmatica.temper.v2.temperd.tickets;

import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// #556, the reads beside the ticket rows: a refusal row that does not decode, a decoded row whose verdict cannot be computed (an
/// `INGESTED` row with no record) and a dedup candidate of either kind. None fails its request, none shows a verdict, each raises
/// `ticket-unreadable(<id>)`. The unreadable set is kept by the process, so every test uses its own ids.
class TicketsUnreadableReadsHttpTest extends SubmitTestBase {
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @Test
    void list_refusalThatDoesNotDecode_isListedUnreadableAmongTheOthers() throws Exception {
        refusal("uagood000000", "budget-over-score-bound", 90);
        refusal("uabad0000000", "no-such-reason", 60);

        var response = harness.get("/api/v1/tickets", SUBMIT_KEY);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(ids(response.body())).containsExactly("uagood000000", "uabad0000000");
        var rows = json(response.body());
        assertThat(rows.get(0).get("state").asString()).isEqualTo("SEALED");
        assertThat(rows.get(1).get("state").asString()).isEqualTo("UNREADABLE");
        assertThat(rows.get(1).get("lane").asString()).isEqualTo(LANE);
        assertThat(absent(rows.get(1), "verdict")).isTrue();
        assertThat(absent(rows.get(1), "cause")).isTrue();
        assertThat(alarms()).contains("ticket-unreadable(uabad0000000)").doesNotContain("uagood000000");

        harness.executeInSchema("UPDATE refusals SET reason = 'budget-over-score-bound' WHERE id = 'uabad0000000'");
        harness.get("/api/v1/tickets", SUBMIT_KEY);

        assertThat(alarms()).doesNotContain("uabad0000000");
    }

    @Test
    void list_rowWhoseVerdictCannotBeComputed_isListedUnreadableAndNeverPassed() throws Exception {
        host("h1", "ACTIVE", 8, "now()");
        var good = idOf(submit(raw(1)));
        harness.insertTicket("ublost000000", LANE, NOW.minusSeconds(60), Ingested.ingested("hash-lost", UtcInstant.fromWire(NOW.toString())));

        var response = harness.get("/api/v1/tickets", SUBMIT_KEY);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(ids(response.body())).containsExactlyInAnyOrder("ublost000000", good);
        assertThat(json(response.body()).get(0).get("state").asString()).isEqualTo("UNREADABLE");
        assertThat(absent(json(response.body()).get(0), "verdict")).isTrue();
        assertThat(response.body()).doesNotContain("PASSED");
        assertThat(alarms()).contains("ticket-unreadable(ublost000000)");
    }

    @Test
    void submit_dedupRowThatDoesNotDecode_booksANewTicket() throws Exception {
        host("h1", "ACTIVE", 8, "now()");
        var first = idOf(submit(raw(1)));
        harness.executeInSchema("UPDATE tickets SET spec = '{\"x\":1}'::jsonb WHERE id = '" + first + "'");

        var second = submit(raw(1));

        assertThat(second.statusCode()).as(second.body()).isEqualTo(200);
        assertThat(isDedup(second)).isFalse();
        assertThat(idOf(second)).isNotEqualTo(first);
        assertThat(alarms()).contains("ticket-unreadable(" + first + ")");
    }

    @Test
    void submit_dedupRowWhoseVerdictFails_booksANewTicket() throws Exception {
        host("h1", "ACTIVE", 8, "now()");
        var first = idOf(submit(raw(1)));
        loseRecord(first);

        var second = submit(raw(1));

        assertThat(second.statusCode()).as(second.body()).isEqualTo(200);
        assertThat(isDedup(second)).isFalse();
        assertThat(idOf(second)).isNotEqualTo(first);
        assertThat(alarms()).contains("ticket-unreadable(" + first + ")");
    }

    /// `INGESTED` with no record stored: the row decodes, its verdict cannot be computed.
    private void loseRecord(String id) throws SQLException {
        var columns = StateCodec.encode(Ingested.ingested("hash-" + id, UtcInstant.fromWire(NOW.toString()))).unwrap();

        harness.executeInSchema("UPDATE tickets SET state = '" + columns.state() + "', state_detail = '" + columns.detail()
                                + "'::jsonb, sealed_hash = 'placeholder' WHERE id = '" + id + "'");
    }

    private void refusal(String id, String reason, long secondsAgo) throws SQLException {
        harness.executeInSchema("INSERT INTO refusals(id, lane, spec, source, reason, refused_at) VALUES ('" + id + "', '" + LANE
                                + "', '{}'::jsonb, 'abc123', '" + reason + "', '" + NOW.minusSeconds(secondsAgo) + "')");
    }

    private String alarms() throws Exception {
        return harness.get("/api/v1/alarms", SUBMIT_KEY).body();
    }

    private static List<String> ids(String body) {
        var ids = new ArrayList<String>();

        json(body).forEach(row -> ids.add(row.get("id").asString()));

        return ids;
    }
}
