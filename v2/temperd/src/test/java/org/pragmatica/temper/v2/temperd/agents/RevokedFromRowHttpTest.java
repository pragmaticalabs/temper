package org.pragmatica.temper.v2.temperd.agents;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 Invariant B, "Every reported id is stated, from its row", breaking input "a held id whose row is `SEALED`" (S3.md
/// `RevokedFromRowTest`; the core's own is `RevokedFromRowCoreTest`): the agent holds a unit whose ticket the controller sealed
/// (a cancel while the agent still had its `grant.json`); the answer to its poll states the id in `revoked[]` (never in
/// `running[]`), the ticket's `audit` column records the revocation with the row state that caused it, and the host's report
/// keeps the id under `revoked_held` (the alarm `revoked-held`). A held id whose row is `RUNNING` on the caller's epoch is the
/// control: stated `running`, nothing audited.
class RevokedFromRowHttpTest extends AgentsTestBase {
    private static final String SEALED_ID = "sealedheld00";

    @Test
    void poll_heldIdWithSealedRow_isStatedRevokedWithAuditAndRevokedHeld() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertSealed(SEALED_ID);

        var stated = answer(post(HOST_A, holding(1, SEALED_ID)));

        assertThat(stated.revoked()).extracting(id -> id.value()).containsExactly(SEALED_ID);
        assertThat(stated.running()).isEmpty();
        assertThat(query("SELECT audit FROM tickets WHERE id = '" + SEALED_ID + "'"))
                .startsWith("revoked from " + HOST_A + " at ").contains("SEALED");
        assertThat(query("SELECT report->'revoked_held'->>0 FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo(SEALED_ID);
    }

    @Test
    void poll_heldIdWithRunningRowOnTheCallersEpoch_isStatedRunningAndNothingIsAudited() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("runningheld0", "RUNNING", "{\"host\":\"" + HOST_A + "\",\"epoch\":1,\"cancel_requested\":false}", 1);

        var stated = answer(post(HOST_A, holding(1, "runningheld0")));

        assertThat(stated.running()).extracting(id -> id.value()).containsExactly("runningheld0");
        assertThat(stated.revoked()).isEmpty();
        assertThat(query("SELECT audit FROM tickets WHERE id = 'running-held'")).isEmpty();
    }

    /// A poll of the host on `epoch` that lists `ids` under `held[]` (units with a `grant.json`, not yet sealed).
    static PollBody holding(long epoch, String... ids) {
        return new PollBody(epoch, "v1", "terms", 100, 100, 0, 0, 0, Partitions.partitions(0, 0, 0), List.of(),
                            Arrays.stream(ids).map(TicketId::fromWire).toList(), List.of(), List.of(), List.of(), List.of());
    }

    private void insertSealed(String id) throws Exception {
        var columns = StateCodec.encode(Sealed.sealed(Verdict.Cancelled.cancelled(), UtcInstant.utcInstant(Instant.now()).unwrap())).unwrap();

        insertTicket(id, columns.state(), columns.detail(), 1);
    }
}
