package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// #329 through HTTP, against a real PostgreSQL: a RUNNING row stored before `since` existed (no `at` in its detail) whose host never polls again. The controller's
/// first read of the row stores its first-seen time in `at` (durable: read back from the table, not from the answer); until first-seen + run deadline +
/// `Ticket.HOST_SEAL_GRACE` the ticket still reads RUNNING; past that bound it reads `LOST(host-unsealed)`. The bound is moved by writing the stored `at` into the past
/// (the time it would have been stamped), because the test cannot wait it out. Breaking input: a stamp only in the host's own poll leaves the row unbounded.
class OldRunningRowOfSilentHostHttpTest extends SubmitTestBase {
    private static final int RUN_DEADLINE = 60;
    private static final String AT = "SELECT state_detail->>'at' FROM tickets WHERE id = '";

    private static RawSpec withDeadline() {
        return RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", List.of("verify"), List.of(), List.of(), Option.some(4), 1, false, List.of(), false, "host",
                               Option.some(RUN_DEADLINE));
    }

    @Test
    void anOldFormatRunningRow_ofAHostThatNeverPollsAgain_isStampedByTheFirstRead_andLostPastTheBound() throws Exception {
        host("h1", "ACTIVE", 64, "now() - interval '10 minutes'");

        var id = idOf(submit(withDeadline()));

        running(id, "h1");

        assertThat(harness.queryString(AT + id + "'")).as("the stored row has no at").isNull();

        var first = json(harness.get("/api/v1/tickets/" + id, SUBMIT_KEY).body());

        assertThat(first.get("state").asString()).startsWith("RUNNING");
        assertThat(harness.queryString(AT + id + "'")).as("the first read stored the first-seen time").isNotNull();

        var graceSeconds = Ticket.HOST_SEAL_GRACE.toSeconds();

        stampedAt(id, RUN_DEADLINE + graceSeconds - 30);
        assertThat(json(harness.get("/api/v1/tickets/" + id, SUBMIT_KEY).body()).get("state").asString()).startsWith("RUNNING");

        stampedAt(id, RUN_DEADLINE + graceSeconds + 30);

        var late = json(harness.get("/api/v1/tickets/" + id, SUBMIT_KEY).body());

        assertThat(late.get("state").asString()).startsWith("SEALED");
        assertThat(late.get("verdict").asString()).isEqualTo("LOST(host-unsealed)");
    }

    private void stampedAt(String id, long secondsAgo) throws Exception {
        harness.executeInSchema("UPDATE tickets SET state_detail = jsonb_set(state_detail, '{at}', to_jsonb(to_char(now() at time zone 'UTC' - interval '"
                                + secondsAgo + " seconds', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"'))) WHERE id = '" + id + "'");
    }
}
