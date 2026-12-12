package org.pragmatica.temper.v2.temperd.tickets;

import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// VR1 and VR9 through HTTP, against a real PostgreSQL (S3.md `VerdictServedBesideRecordTest`). Breaking input: the verdict is
/// never a column, so every read computes it: an ingested record is served with the verdict the protocol's rules give it, a
/// green and a red record give different verdicts, a live ticket has the row and no verdict, and an ingested row whose record is
/// missing is a `500`, never a verdict guessed from the row. The core's own `ReadingCoreTest` states the rules; this proves the
/// served wire.
class VerdictServedBesideRecordTest {
    private static final Instant SUBMITTED = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);

    @TempDir
    Path directory;

    private TemperdHarness harness;

    @BeforeEach
    void launch() throws Exception {
        harness = TemperdHarness.launch(directory);
    }

    @AfterEach
    void close() throws Exception {
        harness.close();
    }

    @Test
    void get_ingestedGreenRecord_isServedBesideItsRowWithVerdictPassed() throws Exception {
        harness.insertTicket("tgreen000000", "lane-a", SUBMITTED, ingested("hash-green"));
        harness.insertRecord("tgreen000000", "hash-green", record("tgreen000000", Exit.Exited.exited(0), Option.some(0), Option.none()));

        var response = harness.get("/api/v1/tickets/tgreen000000", SUBMIT_KEY);
        var body = json(response.body());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body.get("id").asString()).isEqualTo("tgreen000000");
        assertThat(body.get("state").asString()).isEqualTo("INGESTED");
        assertThat(body.get("lane").asString()).isEqualTo("lane-a");
        assertThat(body.get("verdict").asString()).isEqualTo("PASSED");
        assertThat(body.get("record").get("host").asString()).isEqualTo("h1");
        assertThat(body.get("spec").get("repo").asString()).isEqualTo("pragmaticalabs/temper");
    }

    @Test
    void get_ingestedRedRecord_isServedAVerdictOtherThanPassed() throws Exception {
        harness.insertTicket("tred00000000", "lane-a", SUBMITTED, ingested("hash-red"));
        harness.insertRecord("tred00000000", "hash-red", record("tred00000000", Exit.Exited.exited(1), Option.some(1), Option.none()));

        var body = json(harness.get("/api/v1/tickets/tred00000000", SUBMIT_KEY).body());

        assertThat(body.get("verdict").asString()).startsWith("FAILED");
    }

    @Test
    void get_verdictIsComputedOnRead_theRowKeepsOnlyItsState() throws Exception {
        harness.insertTicket("trow00000000", "lane-a", SUBMITTED, ingested("hash-row"));
        harness.insertRecord("trow00000000", "hash-row", record("trow00000000", Exit.Exited.exited(0), Option.some(0), Option.none()));

        harness.get("/api/v1/tickets/trow00000000", SUBMIT_KEY);

        assertThat(harness.queryString("SELECT state FROM tickets WHERE id = 'trow00000000'")).isEqualTo("INGESTED");
        assertThat(harness.queryString("SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'tickets'"
                                       + " AND column_name IN ('verdict', 'cause')")).isEqualTo("0");
    }

    @Test
    void get_waitingTicket_isServedItsRowWithNeitherVerdictNorRecord() throws Exception {
        harness.insertTicket("twait0000000", "lane-a", SUBMITTED, Waiting.waiting());

        var body = json(harness.get("/api/v1/tickets/twait0000000", SUBMIT_KEY).body());

        assertThat(body.get("state").asString()).isEqualTo("WAITING");
        assertThat(absent(body, "verdict")).isTrue();
        assertThat(absent(body, "cause")).isTrue();
        assertThat(absent(body, "record")).isTrue();
    }

    @Test
    void get_runningTicketOnAHostThatPolledJustNow_isServedRunningWithNoVerdict() throws Exception {
        harness.insertHost("h1", Instant.now());
        harness.insertTicket("trun00000000", "lane-a", SUBMITTED, Running.running(host("h1"), 1, false, Option.none()));

        var body = json(harness.get("/api/v1/tickets/trun00000000", SUBMIT_KEY).body());

        assertThat(body.get("state").asString()).isEqualTo("RUNNING(h1, 1)");
        assertThat(absent(body, "verdict")).isTrue();
    }

    @Test
    void get_ingestedRowWithoutItsRecord_answers500NeverAGuessedVerdict() throws Exception {
        harness.insertTicket("tlost0000000", "lane-a", SUBMITTED, ingested("hash-lost"));

        var response = harness.get("/api/v1/tickets/tlost0000000", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.body()).doesNotContain("PASSED", "FAILED");
    }

    private static Ingested ingested(String hash) {
        return Ingested.ingested(hash, UtcInstant.fromWire(SUBMITTED.toString()));
    }
}
