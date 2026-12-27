package org.pragmatica.temper.v2.temperd.tickets;

import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// The S3 first-slice proof, against a real PostgreSQL (see [TemperdHarness]): the launch is the shipped one, so Terra applies
/// the migrations, the slice is built over a real `SqlConnector` and the hand-written routes sit behind the real key validator.
/// The routes' pattern for the later slices: copy a class that uses the harness, change the rows and the paths.
class TicketRouteTest {
    private static final List<String> TABLES = List.of("tickets", "records", "hosts", "accepts", "lane_prio", "blobs", "admin_acts", "refusals", "sealed_hash_conflicts", "upload_refusals");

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
    void start_emptyDatabase_createsTheTenTablesThroughTerraMigrations() throws Exception {
        assertThat(List.of(harness.tablesPresent(TABLES).split(","))).containsExactlyInAnyOrderElementsOf(TABLES);
        // 19 migrations (V019: the repos table, named in none of the ten, and the memory limit of a host; V018: the host_keys table, named in none of the ten; V017: temper#624, the run time and small-slot mark of a ticket and the switch of a host, no new table; V016: O-1224, the overbook pair of a host, no new table; V015: the poll's queue index with the head start of quick jobs, no new table; V014: #576, the booking_mode table; V013: #576, the shape and run evidence columns, no new table; V012: #553, the parent lane column, no new table; V011: #538, the rebook link columns and indexes, no new table): V001..V009 (V009: C-QUEUE-CONVOY, the poll's queue indexes; no new table, the ten tables stay) and V010 (#329: the first-seen stamp of old RUNNING rows)
        assertThat(harness.queryString("SELECT COUNT(*) FROM aether_schema_history WHERE status = 'SUCCESS'")).isEqualTo("19");
    }

    @Test
    void get_storedTicket_answers200WithTheRow() throws Exception {
        harness.insertTicket("t10000000000", "lane-a", Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS), Waiting.waiting());

        var response = harness.get("/api/v1/tickets/t10000000000", SUBMIT_KEY);
        var body = json(response.body());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body.get("id").asString()).isEqualTo("t10000000000");
        assertThat(body.get("state").asString()).isEqualTo("WAITING");
        assertThat(body.get("last_seq").asLong()).isEqualTo(1);
        assertThat(body.get("priority").asInt()).isEqualTo(5);
        assertThat(body.get("source").asString()).isEqualTo("abc123");
    }

    @Test
    void get_missingTicket_answers404() throws Exception {
        assertThat(harness.get("/api/v1/tickets/absent000000", SUBMIT_KEY).statusCode()).isEqualTo(404);
    }

    @Test
    void get_aBuilderKey_isRefusedWith401() throws Exception {
        harness.insertTicket("t20000000000", "lane-a", Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS), Waiting.waiting());

        var response = harness.get("/api/v1/tickets/t20000000000", AGENT_KEY);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).as("no row data in a refusal").doesNotContain("\"state\"", "\"source\"");
    }

    @Test
    void get_unknownKey_isRefusedWith401() throws Exception {
        assertThat(harness.get("/api/v1/tickets/t10000000000", "not-a-configured-key-0123456789abcdef").statusCode()).isEqualTo(401);
    }
}
