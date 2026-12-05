package org.pragmatica.temper.v2.temperd.admin;

import java.util.List;

import org.pragmatica.lang.Option;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// S3 Invariant B, "Retire stops a live host's work" and design 3.2 `RETIRED -> NEW`, breaking input "a poll that races a readmit": the
/// admin readmit is a state change only (`NEW`, the old epoch number stays in the row so it is never reused); the host's NEXT poll
/// issues epoch 2 and gets offers. An upload of a record stamped with the old epoch 1 is refused `409` (the retire sealed that
/// ticket, and a ticket the new epoch runs is not epoch 1's), the new epoch's upload is stored `201`.
class ReadmitIssuesNewEpochTest extends AdminTestBase {
    @Test
    void readmit_thenPoll_issuesEpochTwo_offersTickets_andRefusesTheOldEpochsUpload() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        insertTicket("waiting00000", "WAITING", "{}", 0);
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/retire?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(upload(HOST_A,
                          "held00000000",
                          recordJson("held00000000", HOST_A, 1)).statusCode()).as("a retired host's upload")
                  .isEqualTo(410);
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/readmit?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query("SELECT state || '/' || epoch FROM hosts WHERE name = '" + HOST_A + "'")).as("a state change only")
                  .isEqualTo("NEW/1");
        var first = poll(HOST_A, poll(1, List.of()));

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(answer(first).epoch()).isEqualTo(Option.some(2L));
        assertThat(answer(first).offers()).extracting(offer -> offer.id()
                                                                    .value()).containsExactly("waiting00000");
        assertThat(query("SELECT state || '/' || epoch FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("ACTIVE/2");
        var granted = answer(first).offers().getFirst().seq();
        var accepted = poll(HOST_A, poll(2, List.of(accepted("waiting00000", granted))));

        assertThat(answer(accepted).running()).extracting(id -> id.value()).containsExactly("waiting00000");
        assertThat(upload(HOST_A,
                          "held00000000",
                          recordJson("held00000000", HOST_A, 1)).statusCode()).as("the old epoch's upload, ticket sealed by the retire")
                  .isEqualTo(409);
        assertThat(upload(HOST_A,
                          "waiting00000",
                          recordJson("waiting00000", HOST_A, 1)).statusCode()).as("the old epoch's upload for a ticket of epoch 2")
                  .isEqualTo(409);
        assertThat(query("SELECT count(*) FROM records")).isEqualTo("0");
        stateSealed(HOST_A, 2, "waiting00000", recordJson("waiting00000", HOST_A, 2));
        assertThat(upload(HOST_A,
                          "waiting00000",
                          recordJson("waiting00000", HOST_A, 2)).statusCode()).as("the new epoch's upload")
                  .isEqualTo(201);
        assertThat(query("SELECT state FROM tickets WHERE id = 'waiting00000'")).isEqualTo("INGESTED");
    }

    @Test
    void readmit_ofALiveHost_isRefusedAndWritesNoRow() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/readmit?cause=ours", OPS_KEY).statusCode()).isEqualTo(409);
        assertThat(query("SELECT state FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("ACTIVE");
        assertThat(actCount()).isEqualTo("0");
    }
}
