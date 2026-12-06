package org.pragmatica.temper.v2.temperd.admin;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// S3 Invariant B, "Retire stops a live host's work", breaking input "`retire` of a host that still polls": the host polls
/// (`200`), an admin retires it, and its next poll is `410` with no offers and no write; the retire sealed its `RUNNING` ticket
/// `LOST(host-retired)` in the same transaction (the poll's statement is no longer needed to stop the unit: the agent stops on
/// the `410`), left its `OFFERED` ticket to `K` and left the other host's tickets alone.
class RetireStopsPollHttpTest extends AdminTestBase {
    @Test
    void poll_afterRetireOfAHostThatStillPolls_isGone() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        insertTicket("waiting00000", "WAITING", "{}", 0);
        assertThat(poll(HOST_A, poll(1, List.of())).statusCode()).as("a live host polls").isEqualTo(200);
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/retire?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        var afterPollSeq = query("SELECT answer_seq FROM hosts WHERE name = '" + HOST_A + "'");
        var next = poll(HOST_A, poll(1, List.of()));

        assertThat(next.statusCode()).isEqualTo(410);
        assertThat(next.body()).doesNotContain("offers", "running");
        assertThat(query("SELECT answer_seq || '/' || state FROM hosts WHERE name = '" + HOST_A + "'")).as("the 410 writes nothing")
                  .isEqualTo(afterPollSeq + "/RETIRED");
    }

    @Test
    void retire_sealsTheHostsRunningTicketsLostAndOnlyThose() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        insertTicket("runningona00", "RUNNING", running(HOST_A, 1), 1);
        insertTicket("runningonb00", "RUNNING", running(HOST_B, 1), 1);
        insertTicket("offeredtoa00", "OFFERED", offered(HOST_A, 1, 1), 1);
        insertTicket("waiting00000", "WAITING", "{}", 0);
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/retire?cause=service", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query("SELECT string_agg(id || '/' || state, ',' ORDER BY id) FROM tickets")).isEqualTo("offeredtoa00/OFFERED,runningona00/SEALED,runningonb00/RUNNING,waiting00000/WAITING");
        assertThat(query("SELECT state_detail->>'verdict' FROM tickets WHERE id = 'runningona00'")).isEqualTo("LOST(host-retired)");
        assertThat(query("SELECT state FROM hosts WHERE name = '" + HOST_B + "'")).isEqualTo("ACTIVE");
        assertThat(poll(HOST_B, poll(1, List.of())).statusCode()).as("the other host still polls").isEqualTo(200);
    }
}
