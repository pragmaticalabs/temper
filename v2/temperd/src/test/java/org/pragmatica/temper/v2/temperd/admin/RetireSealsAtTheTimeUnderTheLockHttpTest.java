package org.pragmatica.temper.v2.temperd.admin;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.temperd.LockWaits;

import static org.assertj.core.api.Assertions.assertThat;


/// A transaction that takes row locks decides with a time taken after it holds them. Breaking input: the `hosts` rows are held by
/// another connection while a `retire` waits for its host row, and the holder ends only after the database shows the retire's
/// backend blocked by it ([LockWaits]; a deadline is a failure). The `SEALED` time of the host's running ticket is the time
/// after the wait, not the time the call arrived (and the `admin_acts` row has the same instant: [AdminActClockTest]).
class RetireSealsAtTheTimeUnderTheLockHttpTest extends AdminTestBase {
    @Test
    void retire_waitingForTheHostRow_sealsAtTheTimeItGotIt() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        Instant observed;

        try (var held = holdHosts()) {
            var pending = adminLater("/api/v1/hosts/" + HOST_A + "/retire?cause=ours", OPS_KEY);

            observed = LockWaits.awaitBlockedBy(jdbcUrl(), LockWaits.backendOf(held));
            assertThat(pending.isDone()).as("the retire waits for the host row").isFalse();
            held.commit();
            assertThat(pending.join().statusCode()).isEqualTo(200);
        }

        assertThat(query("SELECT state FROM tickets WHERE id = 'held00000000'")).isEqualTo("SEALED");
        assertThat(Instant.parse(query("SELECT state_detail->>'at' FROM tickets WHERE id = 'held00000000'"))).isAfterOrEqualTo(observed);
    }
}
