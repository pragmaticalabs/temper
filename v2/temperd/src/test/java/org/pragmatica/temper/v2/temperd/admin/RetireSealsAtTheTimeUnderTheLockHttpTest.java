package org.pragmatica.temper.v2.temperd.admin;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// A transaction that takes row locks decides with a time taken after it holds them. Breaking input: the `hosts` rows are held by
/// another connection for 3 s while a `retire` waits for its host row. The `SEALED` time of the host's running ticket is the time
/// after the wait, not the time the call arrived (and the `admin_acts` row has the same instant: [AdminActClockTest]).
class RetireSealsAtTheTimeUnderTheLockHttpTest extends AdminTestBase {
    private static final long HELD_MILLIS = 3_000;

    @Test
    void retire_waitingForTheHostRow_sealsAtTheTimeItGotIt() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held", "RUNNING", running(HOST_A, 1), 1);
        var begun = Instant.now();

        try (var held = holdHosts()) {
            var pending = adminLater("/api/v1/hosts/" + HOST_A + "/retire?cause=ours", OPS_KEY);

            Thread.sleep(HELD_MILLIS);
            held.commit();
            assertThat(pending.join().statusCode()).isEqualTo(200);
        }

        assertThat(query("SELECT state FROM tickets WHERE id = 'held'")).isEqualTo("SEALED");
        assertThat(Instant.parse(query("SELECT state_detail->>'at' FROM tickets WHERE id = 'held'"))).isAfterOrEqualTo(begun.plusMillis(HELD_MILLIS - 1_000));
    }
}
