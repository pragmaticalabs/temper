package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 Invariant B, "One runner", breaking input "the agent killed between `accepted[]` and the answer": the first answer is lost,
/// the restarted agent re-lists the same `accepted[{id, seq}]`. The CAS is idempotent: the answer states the id `running`
/// again, the ticket is not offered a second time, and one row is `RUNNING` (no second runner).
class GrantBeforeStartHttpTest extends AgentsTestBase {
    @Test
    void relist_afterLostAnswer_isIdempotentAndOffersNothingTwice() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("granted00000", "OFFERED", offered(HOST_A, 1, 1, 0), 1);
        var accepts = List.of(accepted("granted00000", 1));

        var first = post(HOST_A, poll(1, accepts));
        var relisted = post(HOST_A, poll(1, accepts));
        var third = post(HOST_A, poll(1, accepts));

        assertThat(answer(first).running()).extracting(id -> id.value()).containsExactly("granted00000");
        assertThat(answer(relisted).running()).extracting(id -> id.value()).containsExactly("granted00000");
        assertThat(answer(relisted).revoked()).isEmpty();
        assertThat(answer(relisted).offers()).isEmpty();
        assertThat(answer(third).running()).extracting(id -> id.value()).containsExactly("granted00000");
        assertThat(query("SELECT state || '/' || last_seq || '/' || (state_detail->>'host') FROM tickets WHERE id = 'granted00000'"))
                .isEqualTo("RUNNING/1/" + HOST_A);
        assertThat(query("SELECT count(*) FROM tickets WHERE state = 'RUNNING'")).isEqualTo("1");
        assertThat(query("SELECT answer_seq FROM hosts WHERE name = '" + HOST_A + "'")).as("one answer per poll").isEqualTo("3");
    }
}
