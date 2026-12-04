package org.pragmatica.temper.v2.temperd.agents;

import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// A transaction that takes row locks decides with a time taken after it holds them, not before it waits for them (a wait of
/// seconds must not leave the decision on a clock that is seconds old). Breaking input: the `hosts` rows are held by another
/// connection for 3 s while a poll or an upload waits for them. The poll's offer is 14 s old when the poll arrives (`K` is 15 s):
/// it is expired by the time the locks come, so the accept is `revoked`. The upload's `INGESTED` time is the time after the wait.
class DecisionsUseTheTimeUnderTheLocksHttpTest extends AgentsTestBase {
    private static final long HELD_MILLIS = 3_000;

    @Test
    void poll_waitingForTheLocks_judgesTheOfferByTheTimeItGotThem() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("aging", "OFFERED", offered(HOST_A, 1, 1, 14), 1);

        var pending = heldWhile(() -> postLater(HOST_A, poll(1, List.of(accepted("aging", 1)))));
        var response = pending.join();

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(answer(response).running()).isEmpty();
        assertThat(answer(response).revoked()).extracting(id -> id.value()).containsExactly("aging");
        assertThat(query("SELECT state FROM tickets WHERE id = 'aging'")).isNotEqualTo("RUNNING");
    }

    @Test
    void upload_waitingForTheLocks_isIngestedAtTheTimeItGotThem() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held", "RUNNING", running(HOST_A, 1), 1);
        stateSealed(HOST_A, 1, "held", recordJson("held", HOST_A, 1, "agent-1"));
        var begun = Instant.now();

        var pending = heldWhile(() -> uploadLater(keyOf(HOST_A), "held", recordJson("held", HOST_A, 1, "agent-1")));
        var response = pending.join();

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(Instant.parse(query("SELECT state_detail->>'at' FROM tickets WHERE id = 'held'")))
                .isAfterOrEqualTo(begun.plusMillis(HELD_MILLIS - 1_000));
    }

    private <T> T heldWhile(Supplier<T> started) throws Exception {
        try (var held = holdHosts()) {
            var pending = started.get();

            Thread.sleep(HELD_MILLIS);
            held.release();
            return pending;
        }
    }
}
