package org.pragmatica.temper.v2.temperd.agents;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.temperd.LockWaits;

import static org.assertj.core.api.Assertions.assertThat;

/// A transaction that takes row locks decides with a time taken after it holds them, not before it waits for them (a wait of
/// seconds must not leave the decision on a clock that is seconds old). Breaking input: the `hosts` rows are held by another
/// connection while a poll or an upload waits for them, and the holder ends only after the database shows the waiter's backend
/// blocked by it ([LockWaits]; a deadline is a failure). The poll's offer is 12 s old when the poll arrives (`K` is 15 s), and the
/// holder also waits until the clock has passed the offer's 15 s (observed, not slept for): it is expired by the time the locks come,
/// so the accept is `revoked`. The upload's `INGESTED` time is the time after the wait.
class DecisionsUseTheTimeUnderTheLocksHttpTest extends AgentsTestBase {
    private static final long OFFER_AGE_SECONDS = 12;
    private static final long OFFER_LIFE_SECONDS = 15;

    @Test
    void poll_waitingForTheLocks_judgesTheOfferByTheTimeItGotThem() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("aging0000000", "OFFERED", offered(HOST_A, 1, 1, OFFER_AGE_SECONDS), 1);
        var expiredAfter = Instant.now().plusSeconds(OFFER_LIFE_SECONDS - OFFER_AGE_SECONDS).plusMillis(100);
        CompletableFuture<HttpResponse<String>> pending;

        try (var held = holdHosts()) {
            pending = postLater(HOST_A, poll(1, List.of(accepted("aging0000000", 1))));
            queuedUntil(held, pending, expiredAfter);
            held.release();
        }
        var response = pending.join();

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(answer(response).running()).isEmpty();
        assertThat(answer(response).revoked()).extracting(id -> id.value()).containsExactly("aging0000000");
        assertThat(query("SELECT state FROM tickets WHERE id = 'aging0000000'")).isNotEqualTo("RUNNING");
    }

    @Test
    void upload_waitingForTheLocks_isIngestedAtTheTimeItGotThem() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        stateSealed(HOST_A, 1, "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1"));
        CompletableFuture<HttpResponse<String>> pending;
        Instant observed;

        try (var held = holdHosts()) {
            pending = uploadLater(keyOf(HOST_A), "held00000000", recordJson("held00000000", HOST_A, 1, "agent-1"));
            observed = queuedUntil(held, pending, Instant.MIN);
            held.release();
        }
        var response = pending.join();

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(Instant.parse(query("SELECT state_detail->>'at' FROM tickets WHERE id = 'held00000000'"))).isAfterOrEqualTo(observed);
    }

    /// Returns once the waiter's backend is seen blocked by `held` and the clock is past `notBefore`; the instant the wait was seen.
    private Instant queuedUntil(HeldLock held, CompletableFuture<?> pending, Instant notBefore) throws Exception {
        var observed = LockWaits.awaitBlockedBy(jdbcUrl(), LockWaits.backendOf(held.connection()));

        LockWaits.awaitClockPast(notBefore);
        assertThat(pending.isDone()).as("the call waits for the held rows").isFalse();
        return observed;
    }
}
