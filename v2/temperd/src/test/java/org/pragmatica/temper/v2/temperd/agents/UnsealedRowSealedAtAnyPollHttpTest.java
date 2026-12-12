package org.pragmatica.temper.v2.temperd.agents;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// #329 (v331 N2, CTO conditions): a RUNNING row whose host never polls again is sealed `LOST(host-unsealed)` and the seal is WRITTEN (the table row turns SEALED), at the
/// next poll of ANY host, once its `at` + the longest preparation + run deadline + `Ticket.HOST_SEAL_GRACE` has passed. Terra has no schedules, so a poll is the controller's
/// tick. Breaking input: with the sweep absent the row stays RUNNING in the table (reads derive the seal, nothing writes it). The control is the same row inside its bound: untouched.
class UnsealedRowSealedAtAnyPollHttpTest extends AgentsTestBase {
    private static final int RUN_DEADLINE = 60;

    private void silentHostRow(String id, long acceptedSecondsAgo) throws Exception {
        var spec = Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", List.of("verify"), List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host",
                                              Option.some(RUN_DEADLINE)),
                              64L << 30).unwrap();

        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail)"
            + " VALUES ('" + id + "', '" + Wire.MAPPER.writeAsString(spec).unwrap() + "'::jsonb, 5, now(), now() + interval '1 hour',"
            + " 1, 'source-sha256', 1, 'RUNNING', '{\"host\":\"" + HOST_A + "\",\"epoch\":1,\"cancel_requested\":false,\"at\":\""
            + Instant.now().minusSeconds(acceptedSecondsAgo) + "\"}'::jsonb)");
    }

    @Test
    void aPollOfAnotherHost_writesTheLostRowOfAHostThatNeverPollsAgain_andLeavesARowInsideItsBound() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        silentHostRow("overdue00000", 600 + RUN_DEADLINE + 600 + 120);
        silentHostRow("inside000000", 60);

        assertThat(post(HOST_B, poll(1, List.of())).statusCode()).isEqualTo(200);

        assertThat(query("SELECT state FROM tickets WHERE id = 'overdue00000'")).isEqualTo("SEALED");
        assertThat(query("SELECT state_detail->>'verdict' FROM tickets WHERE id = 'overdue00000'")).isEqualTo("LOST(host-unsealed)");
        assertThat(query("SELECT state FROM tickets WHERE id = 'inside000000'")).isEqualTo("RUNNING");
    }

    @Test
    void aSweepThatFails_doesNotFailThePoll() throws Exception {
        insertHost(HOST_B, "ACTIVE", 1);
        insertTicket("corrupt00000", "RUNNING", "{\"host\":\"nowhere\"}", 1);

        assertThat(post(HOST_B, poll(1, List.of())).statusCode()).as("a RUNNING row the sweep cannot decode fails the sweep, absorbed (FER), never the poll").isEqualTo(200);
        assertThat(query("SELECT state FROM tickets WHERE id = 'corrupt00000'")).isEqualTo("RUNNING");
    }
}
