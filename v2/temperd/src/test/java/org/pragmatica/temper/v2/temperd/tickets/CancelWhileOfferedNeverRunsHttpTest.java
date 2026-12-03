package org.pragmatica.temper.v2.temperd.tickets;

import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// Invariant B, "offers are revocable", through HTTP (S3.md `CancelWhileOfferedNeverRunsTest`; the core's rule is
/// `CancelWhileOfferedNeverRunsCoreTest`). Breaking input: a cancel while `OFFERED`, with the agent's accept still to come. The
/// cancel seals the row `CANCELLED` in the same call, without the agent; the row an accept would CAS against is then `SEALED`,
/// so the accept matches nothing and no unit ever starts. A repeat is refused, a running ticket is only flagged, an offer
/// older than `K` is cancelled from `WAITING`, and a key without the submit role changes nothing.
class CancelWhileOfferedNeverRunsHttpTest {
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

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
    void cancel_offeredTicket_sealsItCancelledAtOnce_andTheAcceptFindsNoOffer() throws Exception {
        harness.insertTicket("t-offered", "lane-a", NOW.minusSeconds(5), offered(Instant.now()));

        var response = harness.post("/api/v1/tickets/t-offered/cancel", SUBMIT_KEY);
        var body = json(response.body());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body.get("state").asString()).isEqualTo("SEALED(CANCELLED)");
        assertThat(body.get("verdict").asString()).isEqualTo("CANCELLED");
        assertThat(body.get("cause").asString()).isEqualTo("cancelled");
        assertThat(harness.queryString("SELECT state FROM tickets WHERE id = 't-offered'")).isEqualTo("SEALED");
        assertThat(stored("t-offered")).isInstanceOf(Sealed.class);
        assertThat(harness.get("/api/v1/tickets/t-offered", SUBMIT_KEY).body()).contains("SEALED(CANCELLED)");
    }

    @Test
    void cancel_afterTheAcceptWon_flagsTheRunningTicketAndSealsNothing() throws Exception {
        harness.insertTicket("t-running", "lane-a", NOW.minusSeconds(5), Running.running(host("h1"), 1, false));

        var response = harness.post("/api/v1/tickets/t-running/cancel", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(stored("t-running")).isEqualTo(Running.running(host("h1"), 1, true));
        assertThat(absent(json(response.body()), "verdict")).isTrue();
    }

    @Test
    void cancel_offerOlderThanK_isCancelledFromWaiting() throws Exception {
        harness.insertTicket("t-stale", "lane-a", NOW.minusSeconds(100), offered(NOW.minusSeconds(60)));

        var response = harness.post("/api/v1/tickets/t-stale/cancel", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(stored("t-stale")).isInstanceOf(Sealed.class);
    }

    @Test
    void cancel_aSealedTicket_isRefusedWith409_andTheRowIsUnchanged() throws Exception {
        harness.insertTicket("t-sealed", "lane-a", NOW.minusSeconds(5), Sealed.sealed(Verdict.Expired.expired(), at(NOW)));

        var response = harness.post("/api/v1/tickets/t-sealed/cancel", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(stored("t-sealed")).isEqualTo(Sealed.sealed(Verdict.Expired.expired(), at(NOW)));
    }

    @Test
    void cancel_repeat_isRefusedWith409_theFirstSealStays() throws Exception {
        harness.insertTicket("t-twice", "lane-a", NOW.minusSeconds(5), offered(Instant.now()));

        var first = harness.post("/api/v1/tickets/t-twice/cancel", SUBMIT_KEY);
        var second = harness.post("/api/v1/tickets/t-twice/cancel", SUBMIT_KEY);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(stored("t-twice")).isInstanceOf(Sealed.class);
    }

    @Test
    void cancel_missingTicket_answers404() throws Exception {
        assertThat(harness.post("/api/v1/tickets/absent/cancel", SUBMIT_KEY).statusCode()).isEqualTo(404);
    }

    @Test
    void cancel_keyWithoutTheSubmitRole_isRefusedWith403_andTheOfferStays() throws Exception {
        harness.insertTicket("t-guarded", "lane-a", NOW.minusSeconds(5), offered(Instant.now()));

        var response = harness.post("/api/v1/tickets/t-guarded/cancel", AGENT_KEY);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(stored("t-guarded")).isInstanceOf(Offered.class);
    }

    private TicketState stored(String id) throws Exception {
        return StateCodec.decode(harness.queryString("SELECT state FROM tickets WHERE id = '" + id + "'"),
                                 harness.queryString("SELECT state_detail::text FROM tickets WHERE id = '" + id + "'"))
                         .unwrap();
    }

    private static TicketState offered(Instant at) {
        return Offered.offered(HostName.hostName("h1").unwrap(), 1, 1, at(at));
    }

    private static UtcInstant at(Instant instant) {
        return UtcInstant.fromWire(instant.toString());
    }
}
