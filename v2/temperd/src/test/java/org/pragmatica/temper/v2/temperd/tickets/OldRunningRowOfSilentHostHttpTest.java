package org.pragmatica.temper.v2.temperd.tickets;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.verdict.SealBound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// #329 through HTTP, against a real PostgreSQL: a RUNNING row stored before `since` existed (no `at` in its detail) whose host never polls again. The release's migration
/// V010 is the controller's first sight of it: it stores its time as the row's `at` before anything is served (the test applies the migration's own text to the row it
/// inserted, then reads `at` from the table: no read, no poll came between). Until that time + run deadline + `Ticket.HOST_SEAL_GRACE` the ticket still reads RUNNING; past
/// the bound it reads `LOST(host-unsealed)`. The bound is moved by writing the stored `at` into the past, because the test cannot wait it out. Breaking input: no
/// stamp at the first sight leaves a row of a host that never polls again unbounded.
class OldRunningRowOfSilentHostHttpTest extends SubmitTestBase {
    private static final int RUN_DEADLINE = 60;
    private static final String AT = "SELECT state_detail->>'at' FROM tickets WHERE id = '";

    private static RawSpec withDeadline() {
        return RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", List.of("verify"), List.of(), List.of(), Option.some(4), 1, false, List.of(), false, "host",
                               Option.some(RUN_DEADLINE));
    }

    @Test
    void anOldFormatRunningRow_ofAHostThatNeverPollsAgain_isStampedByTheMigration_andLostPastTheBound() throws Exception {
        host("h1", "ACTIVE", 64, "now() - interval '10 minutes'");

        var id = idOf(submit(withDeadline()));

        running(id, "h1");

        assertThat(harness.queryString(AT + id + "'")).as("the stored row has no at").isNull();
        harness.executeInSchema(Files.readString(Path.of("src/main/terra/schema/V010__running_first_seen.sql")));
        assertThat(harness.queryString(AT + id + "'")).as("the migration stored the first-seen time").isNotNull();
        assertThat(json(harness.get("/api/v1/tickets/" + id, SUBMIT_KEY).body()).get("state").asString()).startsWith("RUNNING");

        var graceSeconds = Ticket.HOST_SEAL_GRACE.plus(SealBound.PREPARE).toSeconds();

        stampedAt(id, RUN_DEADLINE + graceSeconds - 30);
        assertThat(json(harness.get("/api/v1/tickets/" + id, SUBMIT_KEY).body()).get("state").asString()).startsWith("RUNNING");

        stampedAt(id, RUN_DEADLINE + graceSeconds + 30);

        var late = json(harness.get("/api/v1/tickets/" + id, SUBMIT_KEY).body());

        assertThat(late.get("verdict").asString()).as("a read past the bound is OVERDUE, never a written LOST").isEqualTo("OVERDUE(host-silent)");
        assertThat(harness.queryString("SELECT state FROM tickets WHERE id = '" + id + "'")).as("the read wrote nothing").isEqualTo("RUNNING");
    }

    /// The cancel is a transaction on the row: it writes the lapse (`LOST(host-unsealed)`) instead of failing on it.
    @Test
    void aCancel_ofAnOverdueRow_writesTheLostLapse() throws Exception {
        host("h1", "ACTIVE", 64, "now() - interval '10 minutes'");

        var id = idOf(submit(withDeadline()));

        running(id, "h1");
        harness.executeInSchema(Files.readString(Path.of("src/main/terra/schema/V010__running_first_seen.sql")));
        stampedAt(id, RUN_DEADLINE + Ticket.HOST_SEAL_GRACE.plus(SealBound.PREPARE).toSeconds() + 30);
        harness.post("/api/v1/tickets/" + id + "/cancel?lane=" + LANE, SUBMIT_KEY);

        assertThat(harness.queryString("SELECT state || '/' || (state_detail->>'verdict') FROM tickets WHERE id = '" + id + "'")).isEqualTo("SEALED/LOST(host-unsealed)");
    }

    /// The CTO's condition: a restart of the controller leaves a stamped `since` as it was. The migration is the only stamp point; its text selects rows with no `at`.
    @Test
    void aSecondApplicationOfTheStamp_neverMovesAStampedRow() throws Exception {
        host("h1", "ACTIVE", 64, "now() - interval '10 minutes'");

        var id = idOf(submit(withDeadline()));

        running(id, "h1");
        harness.executeInSchema(Files.readString(Path.of("src/main/terra/schema/V010__running_first_seen.sql")));

        var first = harness.queryString(AT + id + "'");

        stampedAt(id, 1000);

        var moved = harness.queryString(AT + id + "'");

        harness.executeInSchema(Files.readString(Path.of("src/main/terra/schema/V010__running_first_seen.sql")));

        assertThat(first).isNotNull();
        assertThat(harness.queryString(AT + id + "'")).as("a row that has an at keeps it").isEqualTo(moved);
    }

    private void stampedAt(String id, long secondsAgo) throws Exception {
        harness.executeInSchema("UPDATE tickets SET state_detail = jsonb_set(state_detail, '{at}', to_jsonb(to_char(now() at time zone 'UTC' - interval '"
                                + secondsAgo + " seconds', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"'))) WHERE id = '" + id + "'");
    }
}
