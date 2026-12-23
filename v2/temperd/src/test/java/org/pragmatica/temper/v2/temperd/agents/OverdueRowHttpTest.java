package org.pragmatica.temper.v2.temperd.agents;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// #329, CTO ruling on a RUNNING row past its backstop bound (against a real PostgreSQL): a read shows `OVERDUE(host-silent)` and writes nothing; a late upload from its host still
/// ends it INGESTED (the true result wins); the `LOST(host-unsealed)` is written by the next transaction on the row's host (its poll), not by a poll of another host (no tick), and
/// once it is written a late upload gets 409 and the row stays as written. Breaking input: a read that seals, or a sweep on any poll, or an upload that overwrites a written LOST.
class OverdueRowHttpTest extends AgentsTestBase {
    private static final int RUN_DEADLINE = 60;
    private static final String ID = "overdue00000";

    private void overdueRow() throws Exception {
        var spec = Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", List.of("verify"), List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host",
                                              Option.some(RUN_DEADLINE)),
                              64L << 30).unwrap();

        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail)"
            + " VALUES ('" + ID + "', '" + Wire.MAPPER.writeAsString(spec).unwrap() + "'::jsonb, 5, now(), now() + interval '1 hour',"
            + " 1, 'source-sha256', 1, 'RUNNING', '{\"host\":\"" + HOST_A + "\",\"epoch\":1,\"cancel_requested\":false,\"at\":\""
            + Instant.now().minusSeconds(600 + RUN_DEADLINE + 600 + 120) + "\"}'::jsonb)");
    }

    @Test
    void aRead_ofAnOverdueRow_saysOverdue_andWritesNothing() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        overdueRow();

        var served = get(SUBMIT_KEY, "/api/v1/tickets/" + ID);

        assertThat(served.statusCode()).isEqualTo(200);
        assertThat(served.body()).contains("OVERDUE(host-silent)");
        assertThat(query("SELECT state FROM tickets WHERE id = '" + ID + "'")).as("a read writes nothing").isEqualTo("RUNNING");
    }

    @Test
    void aLateUpload_ofAnOverdueRow_endsItIngested() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        overdueRow();

        var record = recordJson(ID, HOST_A, 1, "agent-1");

        stateSealed(HOST_A, 1, ID, record);

        assertThat(uploadRecord(keyOf(HOST_A), ID, record).statusCode()).isEqualTo(201);
        assertThat(query("SELECT state FROM tickets WHERE id = '" + ID + "'")).isEqualTo("INGESTED");
    }

    @Test
    void theNextPollOfItsHost_writesTheLost_andAPollOfAnotherHostWritesNothing() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        overdueRow();

        assertThat(post(HOST_B, poll(1, List.of())).statusCode()).isEqualTo(200);
        assertThat(query("SELECT state FROM tickets WHERE id = '" + ID + "'")).as("no tick: another host's poll does not write it").isEqualTo("RUNNING");

        assertThat(post(HOST_A, poll(1, List.of())).statusCode()).isEqualTo(200);
        assertThat(query("SELECT state || '/' || (state_detail->>'verdict') FROM tickets WHERE id = '" + ID + "'")).isEqualTo("SEALED/LOST(host-unsealed)");
    }

    @Test
    void aWrittenLost_thenALateUpload_is409_andTheRowIsUnchanged() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        overdueRow();
        post(HOST_A, poll(1, List.of()));

        var before = query("SELECT state_detail::text FROM tickets WHERE id = '" + ID + "'");
        var record = recordJson(ID, HOST_A, 1, "agent-1");

        stateSealed(HOST_A, 1, ID, record);

        assertThat(uploadRecord(keyOf(HOST_A), ID, record).statusCode()).isEqualTo(409);
        assertThat(query("SELECT state_detail::text FROM tickets WHERE id = '" + ID + "'")).isEqualTo(before);
        assertThat(query("SELECT state FROM tickets WHERE id = '" + ID + "'")).isEqualTo("SEALED");
    }

    /// #563: the host polls on but never seals the cancelled ticket. Its bound ends the row; the lane asked for that end, so nothing is booked again.
    @Test
    void thePollThatEndsACancelledOverdueRow_sealsCancelled_andBooksNothing() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        overdueRow();
        sql("UPDATE tickets SET state_detail = state_detail || '{\"cancel_requested\":true}'::jsonb WHERE id = '" + ID + "'");

        assertThat(post(HOST_A, poll(1, List.of())).statusCode()).isEqualTo(200);
        assertThat(query("SELECT count(*) FROM tickets")).as("no second ticket").isEqualTo("1");
        assertThat(query("SELECT state || '/' || (state_detail->>'verdict') FROM tickets WHERE id = '" + ID + "'")).isEqualTo("SEALED/CANCELLED");
    }

    @Test
    void thePollThatEndsAnOverdueRowNobodyCancelled_booksItAgain() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        overdueRow();

        assertThat(post(HOST_A, poll(1, List.of())).statusCode()).isEqualTo(200);
        assertThat(query("SELECT count(*) FROM tickets WHERE rebook_of = '" + ID + "'")).isEqualTo("1");
    }
}
