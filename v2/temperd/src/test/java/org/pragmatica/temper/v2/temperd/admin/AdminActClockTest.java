package org.pragmatica.temper.v2.temperd.admin;

import java.sql.Connection;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// One clock per admin act: `admin_acts.at` is the effect's time, read once inside the effect's transaction after its locks, not
/// the time the call arrived. Breaking input: the rows the act locks are held by another connection for 2 s while the act waits.
/// An act with an effect time (cancel, retire's seal) has the row's `at` equal to the effect's; an act with none (drain, prio) has
/// it after the wait.
class AdminActClockTest extends AdminTestBase {
    private static final long HELD_MILLIS = 2_000;

    private static final String AFTER_THE_WAIT = "SELECT CASE WHEN acted_at > now() - interval '1 second' THEN 'after' ELSE 'before' END FROM admin_acts WHERE verb = '%s'";

    private static final String SAME_INSTANT = "SELECT CASE WHEN abs(extract(epoch FROM ((%s)::timestamptz - (SELECT acted_at FROM admin_acts WHERE verb = '%s')))) < 0.001 THEN 'same' ELSE 'apart' END";

    @Test
    void cancel_waitingForTheTicketRow_logsTheTimeItCancelledAt() throws Exception {
        insertTicket("queued", "WAITING", "{}", 0);
        waitingOn(holdTable("tickets"), "/api/v1/admin/tickets/queued/cancel?cause=ours");
        assertThat(query(AFTER_THE_WAIT.formatted("cancel"))).isEqualTo("after");
        assertThat(query(SAME_INSTANT.formatted("SELECT state_detail->>'at' FROM tickets WHERE id = 'queued'", "cancel"))).isEqualTo("same");
    }

    @Test
    void retire_waitingForTheHostRow_logsTheTimeItSealedAt() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held", "RUNNING", running(HOST_A, 1), 1);
        waitingOn(holdHosts(), "/api/v1/hosts/" + HOST_A + "/retire?cause=ours");
        assertThat(query(AFTER_THE_WAIT.formatted("retire"))).isEqualTo("after");
        assertThat(query(SAME_INSTANT.formatted("SELECT state_detail->>'at' FROM tickets WHERE id = 'held'", "retire"))).isEqualTo("same");
    }

    @Test
    void drain_waitingForTheHostRow_logsTheTimeAfterTheWait() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        waitingOn(holdHosts(), "/api/v1/hosts/" + HOST_A + "/drain?cause=ours");
        assertThat(query(AFTER_THE_WAIT.formatted("drain"))).isEqualTo("after");
    }

    @Test
    void prio_waitingForTheLaneRow_logsTheTimeAfterTheWait() throws Exception {
        waitingOn(holdTable("lane_prio"), "/api/v1/lanes/main/prio?prio=3&cause=ours");
        assertThat(query(AFTER_THE_WAIT.formatted("prio"))).isEqualTo("after");
    }

    private void waitingOn(Connection held, String path) throws Exception {
        try (held) {
            var pending = adminLater(path, OPS_KEY);

            Thread.sleep(HELD_MILLIS);
            held.commit();
            assertThat(pending.join().statusCode()).isEqualTo(200);
        }
    }
}
