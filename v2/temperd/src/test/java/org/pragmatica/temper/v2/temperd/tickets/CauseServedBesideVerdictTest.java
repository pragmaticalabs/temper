package org.pragmatica.temper.v2.temperd.tickets;

import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// A1 / VR9 through HTTP (S3.md `CauseServedBesideVerdictTest`). Breaking input: a verdict served without its cause, or one
/// cause for every red. Each read answers `cause` beside `verdict`: a controller seal answers the cause of its verdict, a red
/// run with no free disk at its end is `disk` and the same run with room is `product`, a lost unit is `orphaned`, a green run is
/// `none`. The `host-silent` cause of a live ticket needs a host silent for `T` = 60 s after the process start; the core's
/// `ReadingCoreTest` holds it, this class does not wait a minute for it.
class CauseServedBesideVerdictTest {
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
    void get_cancelledTicket_isServedCauseCancelled() throws Exception {
        harness.insertTicket("tcancelled00", "lane-a", SUBMITTED, sealed(Verdict.Cancelled.cancelled()));

        var body = json(harness.get("/api/v1/tickets/tcancelled00", SUBMIT_KEY).body());

        assertThat(body.get("verdict").asString()).isEqualTo("CANCELLED");
        assertThat(body.get("cause").asString()).isEqualTo("cancelled");
    }

    @Test
    void get_lostByTheControllerAndExpired_areServedTheirOwnCauses() throws Exception {
        harness.insertTicket("thostless000", "lane-a", SUBMITTED, sealed(Verdict.Lost.lost(LostReason.HOST_RETIRED)));
        harness.insertTicket("texpired0000", "lane-a", SUBMITTED, sealed(Verdict.Expired.expired()));

        var lost = json(harness.get("/api/v1/tickets/thostless000", SUBMIT_KEY).body());
        var expired = json(harness.get("/api/v1/tickets/texpired0000", SUBMIT_KEY).body());

        assertThat(lost.get("verdict").asString()).isEqualTo("LOST(host-retired)");
        assertThat(lost.get("cause").asString()).isNotEqualTo("none");
        assertThat(expired.get("cause").asString()).isEqualTo("expired");
        assertThat(lost.get("cause").asString()).isNotEqualTo(expired.get("cause").asString());
    }

    @Test
    void get_sameRedRun_isDiskWithoutRoomAndProductWithRoom() throws Exception {
        harness.insertTicket("tlow00000000", "lane-a", SUBMITTED, ingested("hash-low"));
        harness.insertRecord("tlow00000000", "hash-low", record("tlow00000000", Exit.Exited.exited(1), Option.some(1), Option.some(100L << 20)));
        harness.insertTicket("troomy000000", "lane-a", SUBMITTED, ingested("hash-roomy"));
        harness.insertRecord("troomy000000", "hash-roomy", record("troomy000000", Exit.Exited.exited(1), Option.some(1), Option.some(100L << 30)));

        var low = json(harness.get("/api/v1/tickets/tlow00000000", SUBMIT_KEY).body());
        var roomy = json(harness.get("/api/v1/tickets/troomy000000", SUBMIT_KEY).body());

        assertThat(low.get("cause").asString()).isEqualTo("disk");
        assertThat(roomy.get("cause").asString()).isEqualTo("product");
        assertThat(low.get("verdict").asString()).isEqualTo(roomy.get("verdict").asString());
    }

    @Test
    void get_lostUnitAndGreenRun_areServedOrphanedAndNone() throws Exception {
        harness.insertTicket("tvanished000", "lane-a", SUBMITTED, ingested("hash-vanished"));
        harness.insertRecord("tvanished000", "hash-vanished", record("tvanished000", Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none(), Option.none()));
        harness.insertTicket("tgreen000000", "lane-a", SUBMITTED, ingested("hash-green"));
        harness.insertRecord("tgreen000000", "hash-green", record("tgreen000000", Exit.Exited.exited(0), Option.some(0), Option.none()));

        var vanished = json(harness.get("/api/v1/tickets/tvanished000", SUBMIT_KEY).body());
        var green = json(harness.get("/api/v1/tickets/tgreen000000", SUBMIT_KEY).body());

        assertThat(vanished.get("cause").asString()).isEqualTo("orphaned");
        assertThat(green.get("cause").asString()).isEqualTo("none");
    }

    private static TicketState sealed(Verdict verdict) {
        return Sealed.sealed(verdict, UtcInstant.fromWire(SUBMITTED.toString()));
    }

    private static Ingested ingested(String hash) {
        return Ingested.ingested(hash, UtcInstant.fromWire(SUBMITTED.toString()));
    }
}
