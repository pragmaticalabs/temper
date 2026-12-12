package org.pragmatica.temper.v2.temperd.tickets;

import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// Invariant B, "offers are revocable", through HTTP (S3.md `CancelWhileOfferedNeverRunsTest`; the core's rule is
/// `CancelWhileOfferedNeverRunsCoreTest`). Breaking input: a cancel while `OFFERED`, with the agent's accept still to come. The
/// cancel seals the row `CANCELLED` in the same call, without the agent; the row an accept would CAS against is then `SEALED`,
/// so the accept matches nothing and no unit ever starts. A repeat is refused, a running ticket is only flagged, an offer
/// older than `K` is cancelled from `WAITING`, a key without the submit role changes nothing, and (C-S3-CANCEL) a cancel naming
/// another lane than the ticket's is refused `409` with the state unchanged (the lane compare binds every non-admin cancel, C-S3-CANCEL as amended).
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
        harness.insertTicket("toffered0000", "lane-a", NOW.minusSeconds(5), offered(Instant.now()));

        var response = harness.post("/api/v1/tickets/toffered0000/cancel?lane=lane-a", SUBMIT_KEY);
        var body = json(response.body());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body.get("state").asString()).isEqualTo("SEALED(CANCELLED)");
        assertThat(body.get("verdict").asString()).isEqualTo("CANCELLED");
        assertThat(body.get("cause").asString()).isEqualTo("cancelled");
        assertThat(harness.queryString("SELECT state FROM tickets WHERE id = 'toffered0000'")).isEqualTo("SEALED");
        assertThat(stored("toffered0000")).isInstanceOf(Sealed.class);
        assertThat(harness.get("/api/v1/tickets/toffered0000", SUBMIT_KEY).body()).contains("SEALED(CANCELLED)");
    }

    @Test
    void cancel_afterTheAcceptWon_flagsTheRunningTicketAndSealsNothing() throws Exception {
        harness.insertTicket("trunning0000", "lane-a", NOW.minusSeconds(5), Running.running(host("h1"), 1, false, Option.none()));

        var response = harness.post("/api/v1/tickets/trunning0000/cancel?lane=lane-a", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(stored("trunning0000")).isEqualTo(Running.running(host("h1"), 1, true, Option.none()));
        assertThat(absent(json(response.body()), "verdict")).isTrue();
    }

    @Test
    void cancel_offerOlderThanK_isCancelledFromWaiting() throws Exception {
        harness.insertTicket("tstale000000", "lane-a", NOW.minusSeconds(100), offered(NOW.minusSeconds(60)));

        var response = harness.post("/api/v1/tickets/tstale000000/cancel?lane=lane-a", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(stored("tstale000000")).isInstanceOf(Sealed.class);
    }

    @Test
    void cancel_aSealedTicket_isRefusedWith409_andTheRowIsUnchanged() throws Exception {
        harness.insertTicket("tsealed00000", "lane-a", NOW.minusSeconds(5), Sealed.sealed(Verdict.Expired.expired(), at(NOW)));

        var response = harness.post("/api/v1/tickets/tsealed00000/cancel?lane=lane-a", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(stored("tsealed00000")).isEqualTo(Sealed.sealed(Verdict.Expired.expired(), at(NOW)));
    }

    @Test
    void cancel_repeat_isRefusedWith409_theFirstSealStays() throws Exception {
        harness.insertTicket("ttwice000000", "lane-a", NOW.minusSeconds(5), offered(Instant.now()));

        var first = harness.post("/api/v1/tickets/ttwice000000/cancel?lane=lane-a", SUBMIT_KEY);
        var second = harness.post("/api/v1/tickets/ttwice000000/cancel?lane=lane-a", SUBMIT_KEY);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(stored("ttwice000000")).isInstanceOf(Sealed.class);
    }

    @Test
    void cancel_missingTicket_answers404() throws Exception {
        assertThat(harness.post("/api/v1/tickets/absent000000/cancel?lane=lane-a", SUBMIT_KEY).statusCode()).isEqualTo(404);
    }

    @Test
    void cancel_keyWithoutTheSubmitRole_isRefusedWith403_andTheOfferStays() throws Exception {
        harness.insertTicket("tguarded0000", "lane-a", NOW.minusSeconds(5), offered(Instant.now()));

        var response = harness.post("/api/v1/tickets/tguarded0000/cancel?lane=lane-a", AGENT_KEY);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(stored("tguarded0000")).isInstanceOf(Offered.class);
    }

    @Test
    void cancel_namingAnotherLane_isRefusedWith409_andTheOfferStays() throws Exception {
        harness.insertTicket("tlaneb000000", "lane-b", NOW.minusSeconds(5), offered(Instant.now()));

        var response = harness.post("/api/v1/tickets/tlaneb000000/cancel?lane=lane-a", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("lane-a");
        assertThat(stored("tlaneb000000")).isInstanceOf(Offered.class);
    }

    @Test
    void cancel_namingAnotherLane_ofAWaitingTicket_leavesItWaiting() throws Exception {
        harness.insertTicket("twaitingb000", "lane-b", NOW.minusSeconds(5), Waiting.waiting());

        var response = harness.post("/api/v1/tickets/twaitingb000/cancel?lane=lane-a", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(stored("twaitingb000")).isEqualTo(Waiting.waiting());
    }

    @Test
    void cancel_namingAnotherLane_ofARunningTicket_doesNotFlagIt() throws Exception {
        harness.insertTicket("trunningb000", "lane-b", NOW.minusSeconds(5), Running.running(host("h1"), 1, false, Option.none()));

        var response = harness.post("/api/v1/tickets/trunningb000/cancel?lane=lane-a", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(stored("trunningb000")).isEqualTo(Running.running(host("h1"), 1, false, Option.none()));
    }

    @Test
    void cancel_namingNoLane_isABadRequest_andTheOfferStays() throws Exception {
        harness.insertTicket("tnolane00000", "lane-a", NOW.minusSeconds(5), offered(Instant.now()));

        assertThat(harness.post("/api/v1/tickets/tnolane00000/cancel", SUBMIT_KEY).statusCode()).isEqualTo(400);
        assertThat(harness.post("/api/v1/tickets/tnolane00000/cancel?lane=", SUBMIT_KEY).statusCode()).isEqualTo(400);
        assertThat(stored("tnolane00000")).isInstanceOf(Offered.class);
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
