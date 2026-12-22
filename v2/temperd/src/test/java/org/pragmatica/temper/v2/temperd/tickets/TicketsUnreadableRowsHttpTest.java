package org.pragmatica.temper.v2.temperd.tickets;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// #556: one row this release cannot decode must not stop the ticket list, and must be seen. Breaking input: one bad row among
/// readable ones. The list and the single read serve it `UNREADABLE` with its plain columns, the alarm `ticket-unreadable(<id>)`
/// names it once, a filter that excludes it never decodes it, and the alarm goes when the row reads again or is gone. The unreadable
/// set is kept by the process, so every test uses its own ids.
class TicketsUnreadableRowsHttpTest {
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final String SPEC_BROKEN = "{\"x\":1}";

    @TempDir
    Path directory;

    private TemperdHarness harness;

    @BeforeEach
    void launch() throws Exception {
        harness = TemperdHarness.launch(directory);
        harness.insertHost("h1", Instant.now());
    }

    @AfterEach
    void close() throws Exception {
        harness.close();
    }

    @Test
    void list_oneBadRowAmongReadableOnes_servesAllAndRaisesOneAlarm() throws Exception {
        harness.insertTicket("tagood000000", "lane-a", ago(90), Waiting.waiting());
        harness.insertTicket("tabad0000000", "lane-a", ago(60), Waiting.waiting());
        harness.insertTicket("tagood000001", "lane-a", ago(30), Waiting.waiting());
        breakSpec("tabad0000000");

        var first = harness.get("/api/v1/tickets", SUBMIT_KEY);
        var second = harness.get("/api/v1/tickets", SUBMIT_KEY);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(ids(first.body())).containsExactly("tagood000000", "tabad0000000", "tagood000001");

        var rows = json(first.body());
        assertThat(rows.get(0).get("state").asString()).isEqualTo("WAITING");
        assertThat(rows.get(1).get("state").asString()).isEqualTo("UNREADABLE");
        assertThat(rows.get(1).get("lane").asString()).isEqualTo("lane-a");
        assertThat(absent(rows.get(1), "spec")).isTrue();
        assertThat(absent(rows.get(1), "record")).isTrue();
        assertThat(absent(rows.get(1), "verdict")).isTrue();
        assertThat(absent(rows.get(1), "cause")).isTrue();
        assertThat(rows.get(2).get("state").asString()).isEqualTo("WAITING");

        var alarms = harness.get("/api/v1/alarms", SUBMIT_KEY);
        assertThat(alarms.statusCode()).isEqualTo(200);
        assertThat(occurrences(alarms.body(), "\"ticket-unreadable(tabad0000000)\"")).isEqualTo(1);

        var single = harness.get("/api/v1/tickets/tabad0000000", SUBMIT_KEY);
        assertThat(single.statusCode()).isEqualTo(200);
        assertThat(json(single.body()).get("state").asString()).isEqualTo("UNREADABLE");
    }

    @Test
    void list_brokenRecordChain_servesTheRowUnreadable() throws Exception {
        harness.insertTicket("tbgood000000", "lane-a", ago(90), Waiting.waiting());
        harness.insertTicket("tbbad0000000", "lane-a", ago(60), ingested());
        harness.insertRecord("tbbad0000000", "hash-i", record("tbbad0000000", Exit.Exited.exited(0), Option.some(0), Option.none()));
        harness.executeInSchema("UPDATE tickets SET sealed_hash = 'broken' WHERE id = 'tbbad0000000'");

        var response = harness.get("/api/v1/tickets", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(ids(response.body())).containsExactly("tbgood000000", "tbbad0000000");
        assertThat(json(response.body()).get(1).get("state").asString()).isEqualTo("UNREADABLE");
        assertThat(absent(json(response.body()).get(1), "record")).isTrue();
        assertThat(absent(json(response.body()).get(1), "verdict")).isTrue();
        assertThat(harness.get("/api/v1/alarms", SUBMIT_KEY).body()).contains("ticket-unreadable(tbbad0000000)");
        assertThat(json(harness.get("/api/v1/tickets/tbbad0000000", SUBMIT_KEY).body()).get("state").asString()).isEqualTo("UNREADABLE");
    }

    @Test
    void list_filterThatExcludesTheBadRow_neverDecodesIt() throws Exception {
        harness.insertTicket("tcgood000000", "lane-a", ago(30), Waiting.waiting());
        // Ingested: the alarms read decodes the open rows itself, so only a closed row shows what the list decoded.
        harness.insertTicket("tcbad0000000", "lane-b", ago(600), ingested());
        breakSpec("tcbad0000000");

        assertThat(ids(harness.get("/api/v1/tickets?lane=lane-a", SUBMIT_KEY).body())).containsExactly("tcgood000000");
        assertThat(ids(harness.get("/api/v1/tickets?since=" + ago(120), SUBMIT_KEY).body())).containsExactly("tcgood000000");
        assertThat(ids(harness.get("/api/v1/tickets?state=RUNNING", SUBMIT_KEY).body())).isEmpty();
        assertThat(ids(harness.get("/api/v1/tickets?state=WAITING", SUBMIT_KEY).body())).containsExactly("tcgood000000");
        assertThat(harness.get("/api/v1/alarms", SUBMIT_KEY).body()).doesNotContain("tcbad0000000");
        assertThat(ids(harness.get("/api/v1/tickets?lane=lane-b", SUBMIT_KEY).body())).containsExactly("tcbad0000000");
    }

    @Test
    void list_stateFilter_keepsTheRowsWhoseShownStateCanStillMatch() throws Exception {
        harness.insertTicket("tegood000000", "lane-a", ago(30), Waiting.waiting());
        harness.insertTicket("tebad0000000", "lane-a", ago(20), Waiting.waiting());
        breakSpec("tebad0000000");

        assertThat(ids(harness.get("/api/v1/tickets?state=WAITING", SUBMIT_KEY).body()))
                .containsExactly("tegood000000", "tebad0000000");
        assertThat(ids(harness.get("/api/v1/tickets?host=h1", SUBMIT_KEY).body())).contains("tebad0000000");
    }

    @Test
    void alarm_goesWhenTheRowReadsAgain() throws Exception {
        harness.insertTicket("tdbad0000000", "lane-a", ago(60), Waiting.waiting());
        var spec = harness.queryString("SELECT spec::text FROM tickets WHERE id = 'tdbad0000000'");
        breakSpec("tdbad0000000");
        harness.get("/api/v1/tickets", SUBMIT_KEY);
        assertThat(harness.get("/api/v1/alarms", SUBMIT_KEY).body()).contains("ticket-unreadable(tdbad0000000)");

        harness.executeInSchema("UPDATE tickets SET spec = '" + spec + "'::jsonb WHERE id = 'tdbad0000000'");
        var repaired = harness.get("/api/v1/tickets/tdbad0000000", SUBMIT_KEY);

        assertThat(json(repaired.body()).get("state").asString()).isEqualTo("WAITING");
        assertThat(harness.get("/api/v1/alarms", SUBMIT_KEY).body()).doesNotContain("ticket-unreadable(tdbad0000000)");
    }

    /// The log and the read of the alarms decode the row's columns only: neither says anything about the record chain.
    @Test
    void alarm_ofABrokenRecordChain_staysWhenTheRowIsReadWithoutItsChain() throws Exception {
        harness.insertTicket("tibad0000000", "lane-a", ago(60), ingested());
        harness.insertRecord("tibad0000000", "hash-i", record("tibad0000000", Exit.Exited.exited(0), Option.some(0), Option.none()));
        var sealed = harness.queryString("SELECT sealed_hash FROM tickets WHERE id = 'tibad0000000'");
        harness.executeInSchema("UPDATE tickets SET sealed_hash = 'broken' WHERE id = 'tibad0000000'");
        harness.get("/api/v1/tickets", SUBMIT_KEY);
        assertThat(harness.get("/api/v1/alarms", SUBMIT_KEY).body()).contains("ticket-unreadable(tibad0000000)");

        assertThat(harness.get("/api/v1/tickets/tibad0000000/log", SUBMIT_KEY).statusCode()).isEqualTo(500);

        assertThat(harness.get("/api/v1/alarms", SUBMIT_KEY).body()).contains("ticket-unreadable(tibad0000000)");

        harness.executeInSchema("UPDATE tickets SET sealed_hash = '" + sealed + "' WHERE id = 'tibad0000000'");
        harness.get("/api/v1/tickets/tibad0000000", SUBMIT_KEY);

        assertThat(harness.get("/api/v1/alarms", SUBMIT_KEY).body()).doesNotContain("ticket-unreadable(tibad0000000)");
    }

    @Test
    void alarm_goesWhenTheRowIsGone() throws Exception {
        harness.insertTicket("thbad0000000", "lane-a", ago(60), Waiting.waiting());
        breakSpec("thbad0000000");
        harness.get("/api/v1/tickets", SUBMIT_KEY);
        assertThat(harness.get("/api/v1/alarms", SUBMIT_KEY).body()).contains("ticket-unreadable(thbad0000000)");

        harness.executeInSchema("DELETE FROM tickets WHERE id = 'thbad0000000'");

        assertThat(harness.get("/api/v1/alarms", SUBMIT_KEY).body()).doesNotContain("ticket-unreadable(");
    }

    @Test
    void single_replacementThatCannotBeRead_neverLooksFinished() throws Exception {
        harness.insertTicket("tforig000000", "lane-a", ago(60), ingested());
        harness.insertTicket("tfrebook0000", "lane-a", ago(30), Waiting.waiting());
        harness.executeInSchema("UPDATE tickets SET rebooked_as = 'tfrebook0000' WHERE id = 'tforig000000'");
        breakSpec("tfrebook0000");

        var response = harness.get("/api/v1/tickets/tforig000000", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response.body()).get("state").asString()).isEqualTo("UNREADABLE");
        assertThat(json(response.body()).get("id").asString()).isEqualTo("tfrebook0000");
        assertThat(json(response.body()).get("original").asString()).isEqualTo("tforig000000");
        assertThat(absent(json(response.body()), "verdict")).isTrue();
    }

    /// Breaking input: the ORIGINAL cannot be read and its re-book passed; a wait on the original must end with the re-book's answer (#538).
    @Test
    void single_originalThatCannotBeRead_answersWithItsReplacement() throws Exception {
        harness.insertTicket("tgorig000000", "lane-a", ago(60), Waiting.waiting());
        harness.insertTicket("tgrebook0000", "lane-a", ago(30), ingested());
        harness.insertRecord("tgrebook0000", "hash-i", record("tgrebook0000", Exit.Exited.exited(0), Option.some(0), Option.none()));
        harness.executeInSchema("UPDATE tickets SET rebooked_as = 'tgrebook0000' WHERE id = 'tgorig000000'");
        breakSpec("tgorig000000");

        var response = harness.get("/api/v1/tickets/tgorig000000", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(200);

        var served = json(response.body());

        assertThat(served.get("id").asString()).isEqualTo("tgrebook0000");
        assertThat(served.get("state").asString()).isEqualTo("INGESTED");
        assertThat(served.get("verdict").toString()).contains("PASSED");
    }

    @Test
    void submit_mutateRepeatedFiveTimes_isStillRefused() throws Exception {
        var sha256 = "b".repeat(64);
        harness.executeInSchema("INSERT INTO blobs(sha256, content, size, last_ref_at) VALUES ('" + sha256
                                + "', '\\x00'::bytea, 1, now() - interval '1 day')");
        var raw = RawSpec.rawSpec("pragmaticalabs/temper", SHA, "mutate", List.of(), List.of(), List.of(), Option.some(1), 5, false,
                                  List.of("m1"), false, "host", Option.none());

        var response = harness.postJson("/api/v1/tickets", SUBMIT_KEY, SubmitTestBase.body(raw, sha256, Option.none()));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("repeat");
    }

    private void breakSpec(String id) throws SQLException {
        harness.executeInSchema("UPDATE tickets SET spec = '" + SPEC_BROKEN + "'::jsonb WHERE id = '" + id + "'");
    }

    private static int occurrences(String text, String part) {
        return (text.length() - text.replace(part, "").length()) / part.length();
    }

    private static List<String> ids(String body) {
        var ids = new ArrayList<String>();

        json(body).forEach(row -> ids.add(row.get("id").asString()));

        return ids;
    }

    private static Instant ago(long seconds) {
        return NOW.minusSeconds(seconds);
    }

    private static TicketState ingested() {
        return Ingested.ingested("hash-i", UtcInstant.fromWire(NOW.toString()));
    }
}
