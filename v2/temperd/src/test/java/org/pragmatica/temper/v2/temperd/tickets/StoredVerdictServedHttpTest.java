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
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// C-445-1 through HTTP, against a real PostgreSQL. Failing input: a ticket sealed under rules version 1 whose record derives differently under the
/// current rules. The read serves the stored verdict and cause, with the exit taken from them; the current derivation is shown apart, in `rederived`,
/// with its rules version, and only where it differs. A row stored before verdicts were stored (nothing in its state detail) is served re-derived and
/// says so. The stored triple lives in `state_detail`: the row has no verdict column (`VerdictServedBesideRecordTest`).
class StoredVerdictServedHttpTest {
    private static final Instant SUBMITTED = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
    private static final String STORED = "{\"verdict\": \"LOST(host-retired)\", \"rules_version\": 1, \"cause\": \"orphaned\"}";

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

    private void arrangeGreenRecord(String id, String stored) throws Exception {
        harness.insertTicket(id, "lane-a", SUBMITTED, Ingested.ingested("hash-" + id, UtcInstant.fromWire(SUBMITTED.toString())));
        harness.insertRecord(id, "hash-" + id, record(id, Exit.Exited.exited(0), Option.some(0), Option.none()));
        harness.executeInSchema("UPDATE tickets SET state_detail = state_detail || '" + stored + "'::jsonb WHERE id = '" + id + "'");
    }

    @Test
    void get_aTicketSealedUnderVersion1_isServedItsStoredVerdictAndCause_andTheCurrentDerivationApart() throws Exception {
        arrangeGreenRecord("tstored00001", STORED);

        var body = json(harness.get("/api/v1/tickets/tstored00001", SUBMIT_KEY).body());

        assertThat(body.get("verdict").asString()).isEqualTo("LOST(host-retired)");
        assertThat(body.get("cause").asString()).isEqualTo("orphaned");
        assertThat(body.get("rederived").get("verdict").asString()).isEqualTo("PASSED");
        assertThat(body.get("rederived").get("rules_version").asInt()).isEqualTo(VerdictRules.VERDICT_RULES_VERSION);
    }

    @Test
    void list_aTicketSealedUnderVersion1_isServedTheSameStoredVerdict() throws Exception {
        arrangeGreenRecord("tstored00002", STORED);

        var rows = json(harness.get("/api/v1/tickets?lane=lane-a", SUBMIT_KEY).body());

        assertThat(rows.get(0).get("verdict").asString()).isEqualTo("LOST(host-retired)");
        assertThat(rows.get(0).get("cause").asString()).isEqualTo("orphaned");
    }

    @Test
    void get_aRowStoredBeforeVerdictsWere_isServedReDerived_andLabelled() throws Exception {
        arrangeGreenRecord("tlegacy00001", "{}");

        var body = json(harness.get("/api/v1/tickets/tlegacy00001", SUBMIT_KEY).body());

        assertThat(body.get("verdict").asString()).isEqualTo("PASSED");
        assertThat(body.get("rederived").get("verdict").asString()).isEqualTo("PASSED");
        assertThat(body.get("rederived").get("rules_version").asInt()).isEqualTo(VerdictRules.VERDICT_RULES_VERSION);
    }

    @Test
    void get_aStoredVerdictOfTheCurrentVersion_carriesNoRederived() throws Exception {
        arrangeGreenRecord("tcurrent0001", "{\"verdict\": \"PASSED\", \"rules_version\": " + VerdictRules.VERDICT_RULES_VERSION + ", \"cause\": \"none\"}");

        var body = json(harness.get("/api/v1/tickets/tcurrent0001", SUBMIT_KEY).body());

        assertThat(body.get("verdict").asString()).isEqualTo("PASSED");
        assertThat(absent(body, "rederived")).isTrue();
    }
}
