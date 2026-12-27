package org.pragmatica.temper.v2.temperd.admin;

import java.util.List;

import org.pragmatica.lang.Option;

import org.pragmatica.temper.v2.temperd.rows.TestHostKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// S3 Invariant B, "Retire stops a live host's work" and design 3.2 `RETIRED -> NEW`, breaking input "a poll that races a readmit": the
/// admin readmit is a state change only (`NEW`, the old epoch number stays in the row so it is never reused); the old key is
/// forgotten, and the first poll with a new key issues epoch 2 and gets no offer; it gets offers once an operator undrains it (temper#603). An upload of a record stamped with the old epoch 1 is refused `409` (the retire sealed that
/// ticket, and a ticket the new epoch runs is not epoch 1's), the new epoch's upload is stored `201`.
class ReadmitIssuesNewEpochTest extends AdminTestBase {
    @Test
    void readmit_thenPoll_issuesEpochTwo_offersTicketsOnceUndrained_andRefusesTheOldEpochsUpload() throws Exception {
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
        assertThat(poll(HOST_A, poll(1, List.of())).statusCode()).as("the readmit revoked the old key").isEqualTo(401);
        TestHostKey.insert(jdbcUrl(), HOST_A);
        var first = poll(HOST_A, poll(1, List.of()));

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(answer(first).epoch()).isEqualTo(Option.some(2L));
        assertThat(answer(first).offers()).as("closed until an operator opens it, temper#603").isEmpty();
        assertThat(query("SELECT state || '/' || epoch FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("DRAINING/2");
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/undrain?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        var opened = poll(HOST_A, poll(2, List.of()));

        assertThat(answer(opened).offers()).extracting(offer -> offer.id()
                                                                     .value()).containsExactly("waiting00000");
        assertThat(query("SELECT state || '/' || epoch FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("ACTIVE/2");
        var granted = answer(opened).offers().getFirst().seq();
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

    /// temper#603, breaking input: the first poll ever of a host while a ticket that fits it waits. Before, that poll's answer already carried the offer.
    @Test
    void aHostNobodyKnows_getsAnEpochAndNoOffer_untilItIsUndrained() throws Exception {
        insertTicket("waiting00000", "WAITING", "{}", 0);
        var first = poll(HOST_A, poll(0, List.of()));

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(answer(first).epoch()).isEqualTo(Option.some(1L));
        assertThat(answer(first).offers()).isEmpty();
        assertThat(answer(poll(HOST_A, poll(1, List.of()))).offers()).as("later polls do not open it either").isEmpty();
        assertThat(query("SELECT state || '/' || epoch FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("DRAINING/1");
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/undrain?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(answer(poll(HOST_A, poll(1, List.of()))).offers()).extracting(offer -> offer.id()
                                                                                              .value()).containsExactly("waiting00000");
    }

    @Test
    void readmit_ofALiveHost_isRefusedAndWritesNoRow() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/readmit?cause=ours", OPS_KEY).statusCode()).isEqualTo(409);
        assertThat(query("SELECT state FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("ACTIVE");
        assertThat(actCount()).isEqualTo("0");
    }
}
