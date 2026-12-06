package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.agents.RevokedFromRowHttpTest.holding;

/// S3 Invariant B, "Every reported id is stated, from its row", breaking input "a query that returns no row (stated in neither
/// list)" (S3.md `MissingRowStatesNothingTest`; the core's own is `MissingRowStatesNothingCoreTest`): the agent holds an id no
/// `tickets` row has. Absence never acts: the id is in neither `running[]` nor `revoked[]`, the host's report keeps no
/// `revoked_held` for it, and the poll still answers `200` (a missing row is not an error of the poll). The control rides the
/// same poll: a held id that has a `RUNNING` row on the caller's epoch is stated `running`.
class MissingRowStatesNothingHttpTest extends AgentsTestBase {
    @Test
    void poll_heldIdWithNoRow_isStatedInNeitherListBesideAnIdThatHasOne() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("hasrow000000", "RUNNING", "{\"host\":\"" + HOST_A + "\",\"epoch\":1,\"cancel_requested\":false}", 1);

        var response = post(HOST_A, holding(1, "hasrow000000", "norow0000000"));
        var stated = answer(response);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(stated.running()).extracting(id -> id.value()).containsExactly("hasrow000000");
        assertThat(stated.revoked()).isEmpty();
        assertThat(query("SELECT jsonb_array_length(report->'revoked_held') FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("0");
        assertThat(query("SELECT count(*) FROM tickets WHERE id = 'norow0000000'")).isEqualTo("0");
    }
}
