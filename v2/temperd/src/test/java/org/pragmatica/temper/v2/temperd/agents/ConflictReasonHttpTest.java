package org.pragmatica.temper.v2.temperd.agents;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;

import static org.assertj.core.api.Assertions.assertThat;

/// #453 defect 3, the controller's half: the `409` of `PUT /agent/v1/records/{id}` names its reason in the problem `detail`, so the agent can tell "the hash is not stated yet" (heals at the next
/// poll) from "the ticket is already sealed" (never heals). Any other `409` keeps its own text.
class ConflictReasonHttpTest extends AgentsTestBase {
    @Test
    void aPutBeforeThePollStatedTheHash_names_notStated() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);

        var early = uploadRecord(keyOf(HOST_A), "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1"));

        assertThat(early.statusCode()).isEqualTo(409);
        assertThat(early.body()).contains("not-stated");
    }

    @Test
    void aPutForASealedTicket_names_ticketSealed() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        var columns = StateCodec.encode(Sealed.sealed(Verdict.Cancelled.cancelled(), UtcInstant.utcInstant(Instant.now()).unwrap())).unwrap();
        insertTicket("sealed000000", columns.state(), columns.detail(), 1);

        var late = uploadRecord(keyOf(HOST_A), "sealed000000", recordJson("sealed000000", HOST_A, 1, "agent-1"));

        assertThat(late.statusCode()).isEqualTo(409);
        assertThat(late.body()).contains("ticket-sealed");
    }

    @Test
    void aPutFromAnotherEpoch_namesNeitherReason() throws Exception {
        insertHost(HOST_A, "ACTIVE", 2);
        insertTicket("rerun0000000", "RUNNING", running(HOST_A, 2), 1);

        var stale = uploadRecord(keyOf(HOST_A), "rerun0000000", recordJson("rerun0000000", HOST_A, 1, "agent-1"));

        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(stale.body()).doesNotContain("ticket-sealed").doesNotContain("not-stated");
    }
}
