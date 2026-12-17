package org.pragmatica.temper.v2.temperd.admin;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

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
}
