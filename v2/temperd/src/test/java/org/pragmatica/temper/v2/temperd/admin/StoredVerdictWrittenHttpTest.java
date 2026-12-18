package org.pragmatica.temper.v2.temperd.admin;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;
import org.pragmatica.temper.v2.temperd.agents.TestArchive;

import static org.assertj.core.api.Assertions.assertThat;


/// The WRITE side of C-445-1 through HTTP, against a real PostgreSQL (`StoredVerdictServedHttpTest` arranges `state_detail` by SQL and so pins only the decode). A real record upload turns the
/// row `INGESTED` and stores its verdict, the rules version it was derived under and its cause (`RecordTransaction.store`, `StateCodec.ofIngested`); a controller seal, a retire and a cancel, stores
/// the same triple (`StateCodec.ofSealed`). Each test reads `state_detail` back and asserts the exact stored values.
class StoredVerdictWrittenHttpTest extends AdminTestBase {
    private static final String VERSION = String.valueOf(VerdictRules.VERDICT_RULES_VERSION);

    @Test
    void upload_ofARecord_storesItsVerdictRulesVersionAndCauseOnTheIngestedRow() throws Exception {
        var id = "writeupload0";
        var record = recordJson(id, HOST_A, 1);

        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(id, "RUNNING", running(HOST_A, 1), 1);
        stateSealed(HOST_A, 1, id, record);

        assertThat(upload(HOST_A, id, record).statusCode()).isEqualTo(201);
        assertThat(query("SELECT state FROM tickets WHERE id = '" + id + "'")).isEqualTo("INGESTED");
        assertThat(stored(id)).isEqualTo("REFUSED(raw-selector)/" + VERSION + "/refused");
    }

    @Test
    void upload_ofAGreenRecord_storesPassedWithTheCurrentRulesVersionAndCauseNone() throws Exception {
        var id = "writegreen00";
        var record = greenRecordJson(id);

        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(id, "RUNNING", running(HOST_A, 1), 1);
        stateSealed(HOST_A, 1, id, record);

        assertThat(upload(HOST_A, id, record).statusCode()).isEqualTo(201);
        assertThat(query("SELECT state FROM tickets WHERE id = '" + id + "'")).isEqualTo("INGESTED");
        assertThat(stored(id)).isEqualTo("PASSED/" + VERSION + "/none");
    }

    @Test
    void retire_sealingARunningTicketLost_storesItsVerdictRulesVersionAndCause() throws Exception {
        var id = "writeretire0";

        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(id, "RUNNING", running(HOST_A, 1), 1);

        assertThat(admin("/api/v1/hosts/" + HOST_A + "/retire?cause=service", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query("SELECT state FROM tickets WHERE id = '" + id + "'")).isEqualTo("SEALED");
        assertThat(stored(id)).isEqualTo("LOST(host-retired)/" + VERSION + "/orphaned");
    }

    @Test
    void cancel_sealingAWaitingTicket_storesItsVerdictRulesVersionAndCause() throws Exception {
        var id = "writecancel0";

        insertTicket(id, "WAITING", "{}", 0);

        assertThat(admin("/api/v1/admin/tickets/" + id + "/cancel?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query("SELECT state FROM tickets WHERE id = '" + id + "'")).isEqualTo("SEALED");
        assertThat(stored(id)).isEqualTo("CANCELLED/" + VERSION + "/cancelled");
    }

    /// The stored triple of the row, as `verdict/rules_version/cause` read from `state_detail`.
    private String stored(String id) throws Exception {
        return query("SELECT (state_detail->>'verdict') || '/' || (state_detail->>'rules_version') || '/' || (state_detail->>'cause') FROM tickets WHERE id = '" + id + "'");
    }

    /// A record of a build of host-a, epoch 1, that exited 0, as the agent uploads it (JSON), with the archive reference.
    private static String greenRecordJson(String id) {
        var at = UtcInstant.fromWire("2026-12-03T10:00:00Z");
        var green = TicketRecord.ticketRecord(TicketId.fromWire(id), Option.none(), HOST_A, 1, "v1", at, Option.some(at), Option.some(at), Option.some(at), Option.none(), Exit.Exited.exited(0),
                                              Option.some(0), false, WindowKills.NONE, WindowDeltas.quiet(), Counts.none(), ManifestResult.unspecified(), Summary.empty(), Option.none(),
                                              Option.none(), Option.none(), Option.none())
                                    .unwrap();
        var json = ProtocolJson.mapper().writeAsString(green).unwrap();

        return json.substring(0, json.length() - 1) + ",\"archive\":{\"sha256\":\"" + TestArchive.sha256(TestArchive.archive()) + "\",\"size\":" + TestArchive.archive().length + "}}";
    }
}
