package org.pragmatica.temper.v2.temperd.tickets;

import java.nio.file.Path;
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
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// A1 / L6 through HTTP (S3.md `TicketsSinceListsSealedTest`). Breaking input: a list read (`since=`) that omits `cause`, or a
/// sealed ticket missing from it. Tickets in every state sit in one table; `since=` lists those submitted at or after it,
/// oldest first, the sealed and the ingested among them, each with its verdict and its cause. The lane, host and state filters
/// narrow it and a part the route cannot read is a `400`.
class TicketsSinceListsSealedTest {
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @TempDir
    Path directory;

    private TemperdHarness harness;

    @BeforeEach
    void launch() throws Exception {
        harness = TemperdHarness.launch(directory);
        harness.insertHost("h1", Instant.now());
        harness.insertTicket("t-before", "lane-a", ago(300), sealed());
        harness.insertTicket("t-sealed", "lane-a", ago(90), sealed());
        harness.insertTicket("t-ingested", "lane-b", ago(60), ingested());
        harness.insertRecord("t-ingested", "hash-i", record("t-ingested", Exit.Exited.exited(0), Option.some(0), Option.none()));
        harness.insertTicket("t-waiting", "lane-a", ago(45), Waiting.waiting());
        harness.insertTicket("t-offered", "lane-a", ago(30), Offered.offered(host("h1"), 1, 1, UtcInstant.fromWire(Instant.now().toString())));
    }

    @AfterEach
    void close() throws Exception {
        harness.close();
    }

    @Test
    void list_sinceAMoment_includesTheSealedAndTheIngestedOldestFirstEachWithVerdictAndCause() throws Exception {
        var response = harness.get("/api/v1/tickets?since=" + ago(120), SUBMIT_KEY);
        var rows = json(response.body());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(ids(response.body())).containsExactly("t-sealed", "t-ingested", "t-waiting", "t-offered");
        assertThat(rows.get(0).get("verdict").asString()).isEqualTo("CANCELLED");
        assertThat(rows.get(0).get("cause").asString()).isEqualTo("cancelled");
        assertThat(rows.get(1).get("verdict").asString()).isEqualTo("PASSED");
        assertThat(rows.get(1).get("cause").asString()).isEqualTo("none");
        assertThat(absent(rows.get(2), "verdict")).isTrue();
    }

    @Test
    void list_sinceAMoment_leavesOutWhatWasSubmittedBefore() throws Exception {
        assertThat(ids(harness.get("/api/v1/tickets?since=" + ago(120), SUBMIT_KEY).body())).doesNotContain("t-before");
        assertThat(ids(harness.get("/api/v1/tickets?since=" + ago(400), SUBMIT_KEY).body())).contains("t-before");
    }

    @Test
    void list_withoutSince_listsEveryTicketInEveryState() throws Exception {
        assertThat(ids(harness.get("/api/v1/tickets", SUBMIT_KEY).body()))
                .containsExactly("t-before", "t-sealed", "t-ingested", "t-waiting", "t-offered");
    }

    @Test
    void list_stateFilter_narrowsToThatState_andSealedStaysListable() throws Exception {
        assertThat(ids(harness.get("/api/v1/tickets?state=SEALED&since=" + ago(400), SUBMIT_KEY).body()))
                .containsExactly("t-before", "t-sealed");
        assertThat(ids(harness.get("/api/v1/tickets?state=WAITING", SUBMIT_KEY).body())).containsExactly("t-waiting");
    }

    @Test
    void list_laneFilter_narrowsToThatLane() throws Exception {
        assertThat(ids(harness.get("/api/v1/tickets?lane=lane-b", SUBMIT_KEY).body())).containsExactly("t-ingested");
    }

    @Test
    void list_hostFilter_narrowsToTicketsLeasedToThatHost() throws Exception {
        assertThat(ids(harness.get("/api/v1/tickets?host=h1", SUBMIT_KEY).body())).containsExactly("t-offered");
        assertThat(ids(harness.get("/api/v1/tickets?host=h2", SUBMIT_KEY).body())).isEmpty();
    }

    @Test
    void list_partTheRouteCannotRead_answers400() throws Exception {
        assertThat(harness.get("/api/v1/tickets?since=yesterday", SUBMIT_KEY).statusCode()).isEqualTo(400);
        assertThat(harness.get("/api/v1/tickets?state=DONE", SUBMIT_KEY).statusCode()).isEqualTo(400);
        assertThat(harness.get("/api/v1/tickets?host=Not_A_Host", SUBMIT_KEY).statusCode()).isEqualTo(400);
    }

    @Test
    void list_keyWithoutTheSubmitRole_isRefusedWith403() throws Exception {
        var response = harness.get("/api/v1/tickets?since=" + ago(400), AGENT_KEY);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).doesNotContain("t-sealed");
    }

    private static List<String> ids(String body) {
        var ids = new ArrayList<String>();

        json(body).forEach(row -> ids.add(row.get("id").asString()));

        return ids;
    }

    private static Instant ago(long seconds) {
        return NOW.minusSeconds(seconds);
    }

    private static TicketState sealed() {
        return Sealed.sealed(Verdict.Cancelled.cancelled(), UtcInstant.fromWire(NOW.toString()));
    }

    private static TicketState ingested() {
        return Ingested.ingested("hash-i", UtcInstant.fromWire(NOW.toString()));
    }
}
