package org.pragmatica.temper.v2.temperd.admin;

import java.sql.Connection;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.temperd.LockWaits;

import static org.assertj.core.api.Assertions.assertThat;


/// One clock per admin act: `admin_acts.at` is the effect's time, read once inside the effect's transaction after its locks, not
/// the time the call arrived. Breaking input: the rows the act locks are held by another connection while the act waits, and the
/// holder ends only after the database shows the act's backend blocked by it ([LockWaits]; a deadline is a failure).
/// An act with an effect time (cancel, retire's seal) has the row's `at` equal to the effect's; an act with none (drain, prio) has
/// it after the wait.
class AdminActClockTest extends AdminTestBase {
    private static final String AFTER_THE_WAIT = "SELECT CASE WHEN acted_at >= '%s'::timestamptz THEN 'after' ELSE 'before' END FROM admin_acts WHERE verb = '%s'";

    private static final String SAME_INSTANT = "SELECT CASE WHEN abs(extract(epoch FROM ((%s)::timestamptz - (SELECT acted_at FROM admin_acts WHERE verb = '%s')))) < 0.001 THEN 'same' ELSE 'apart' END";

    @Test
    void cancel_waitingForTheTicketRow_logsTheTimeItCancelledAt() throws Exception {
        insertTicket("queued000000", "WAITING", "{}", 0);
        var observed = waitingOn(holdTable("tickets"), "/api/v1/admin/tickets/queued000000/cancel?cause=ours");
        assertThat(query(AFTER_THE_WAIT.formatted(observed, "cancel"))).isEqualTo("after");
        assertThat(query(SAME_INSTANT.formatted("SELECT state_detail->>'at' FROM tickets WHERE id = 'queued000000'", "cancel"))).isEqualTo("same");
    }

    @Test
    void retire_waitingForTheHostRow_logsTheTimeItSealedAt() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        var observed = waitingOn(holdHosts(), "/api/v1/hosts/" + HOST_A + "/retire?cause=ours");
        assertThat(query(AFTER_THE_WAIT.formatted(observed, "retire"))).isEqualTo("after");
        assertThat(query(SAME_INSTANT.formatted("SELECT state_detail->>'at' FROM tickets WHERE id = 'held00000000'", "retire"))).isEqualTo("same");
    }

    @Test
    void drain_waitingForTheHostRow_logsTheTimeAfterTheWait() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        var observed = waitingOn(holdHosts(), "/api/v1/hosts/" + HOST_A + "/drain?cause=ours");
        assertThat(query(AFTER_THE_WAIT.formatted(observed, "drain"))).isEqualTo("after");
    }

    @Test
    void prio_waitingForTheLaneRow_logsTheTimeAfterTheWait() throws Exception {
        var observed = waitingOn(holdTable("lane_prio"), "/api/v1/lanes/main/prio?prio=3&cause=ours");
        assertThat(query(AFTER_THE_WAIT.formatted(observed, "prio"))).isEqualTo("after");
    }

    /// The act is called while `held` holds its rows; `held` commits once the act's backend is seen blocked by it. Returns the instant
    /// that was seen, before which the act cannot have got its locks.
    private Instant waitingOn(Connection held, String path) throws Exception {
        try (held) {
            var pending = adminLater(path, OPS_KEY);
            var observed = LockWaits.awaitBlockedBy(jdbcUrl(), LockWaits.backendOf(held));

            assertThat(pending.isDone()).as("the act waits for the held rows").isFalse();
            held.commit();
            assertThat(pending.join().statusCode()).isEqualTo(200);
            return observed;
        }
    }
}
