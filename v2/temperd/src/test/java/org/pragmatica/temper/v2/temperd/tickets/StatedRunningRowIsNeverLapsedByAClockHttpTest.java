package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.verdict.SealBound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// #453 defect 2 (ruling C-453-2) through HTTP, against a real PostgreSQL: a RUNNING row whose `tickets.sealed_hash` is set (the host stated the record's hash and the upload has
/// not landed) is read with that column, and no clock lapses it: a read a day past the old bound is RUNNING, not `OVERDUE(host-silent)`, and a cancel (a transaction on the row)
/// writes no `LOST(host-unsealed)`. The same row without the stated hash is OVERDUE, so the column alone separates them. Breaking input: a row mapper that drops the column
/// reads every row as unstated, and the old bound lapses the stated one.
class StatedRunningRowIsNeverLapsedByAClockHttpTest extends SubmitTestBase {
    private static final int RUN_DEADLINE = 60;
    private static final long A_DAY_PAST_THE_BOUND = RUN_DEADLINE + Ticket.HOST_SEAL_GRACE.plus(SealBound.PREPARE).toSeconds() + 86_400;

    private static RawSpec withDeadline() {
        return RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", List.of("verify"), List.of(), List.of(), Option.some(4), 1, false, List.of(), false, "host",
                               Option.some(RUN_DEADLINE));
    }

    private String oldRunning(boolean stated) throws Exception {
        host("h1", "ACTIVE", 64, "now()");

        var id = idOf(submit(withDeadline()));

        running(id, "h1");
        harness.executeInSchema("UPDATE tickets SET state_detail = jsonb_set(state_detail, '{at}', to_jsonb(to_char(now() at time zone 'UTC' - interval '" + A_DAY_PAST_THE_BOUND
                                + " seconds', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"'))) WHERE id = '" + id + "'");
        if (stated) {
            harness.executeInSchema("UPDATE tickets SET sealed_hash = repeat('a', 64) WHERE id = '" + id + "'");
        }
        return id;
    }

    @Test
    void aStatedRow_aDayPastTheOldBound_readsRunning_andACancelWritesNoLapse() throws Exception {
        var id = oldRunning(true);
        var read = json(harness.get("/api/v1/tickets/" + id, SUBMIT_KEY).body());

        assertThat(read.get("state").asString()).startsWith("RUNNING");
        assertThat(read.toString()).doesNotContain("OVERDUE");

        harness.post("/api/v1/tickets/" + id + "/cancel?lane=" + LANE, SUBMIT_KEY);

        assertThat(harness.queryString("SELECT state FROM tickets WHERE id = '" + id + "'")).isEqualTo("RUNNING");
    }

    @Test
    void anUnstatedRow_atTheSameAge_isStillOverdue() throws Exception {
        var id = oldRunning(false);

        assertThat(json(harness.get("/api/v1/tickets/" + id, SUBMIT_KEY).body()).get("verdict").asString()).isEqualTo("OVERDUE(host-silent)");
    }
}
