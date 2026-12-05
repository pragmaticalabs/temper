package org.pragmatica.temper.v2.temperd.gate;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// G2: the first verdict at a head is final. A REJECT then an ACCEPT at one (pr, sha) answers `409 conflict` with the stored REJECT and
/// leaves one row; the same verdict again answers `200 exists`; the first post answers `201 written`. An upsert would turn the second
/// verdict into the stored one, which is the mutation this test must catch.
class AcceptWrittenOnceTest extends GateTestBase {
    @Test
    void aFirstVerdict_isWrittenWith201_andServedBack() throws Exception {
        var posted = post(ADMIN_KEY, body(7, SHA_A, "accept"));

        assertThat(posted.statusCode()).as(posted.body()).isEqualTo(201);
        assertThat(answer(posted).path("outcome").asString()).isEqualTo("written");
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
        var served = json(accepts(SUBMIT_KEY, "?pr=7&sha=" + SHA_A).body());

        assertThat(served.size()).isEqualTo(1);
        assertThat(served.get(0).path("verdict").asString()).isEqualTo("accept");
        assertThat(served.get(0).path("by").asString()).isEqualTo("rev-1");
        assertThat(served.get(0).path("accepted_at").asString()).as("the controller's time, never the caller's").isNotEmpty();
    }

    @Test
    void aRejectThenAnAccept_atOneHead_isA409_andTheRejectStays() throws Exception {
        assertThat(post(ADMIN_KEY, body(7, SHA_A, "reject")).statusCode()).as("control: the first post").isEqualTo(201);

        var second = post(ADMIN_KEY, body(7, SHA_A, "accept"));

        assertThat(second.statusCode()).as(second.body()).isEqualTo(409);
        assertThat(answer(second).path("outcome").asString()).as(second.body()).isEqualTo("conflict");
        assertThat(answer(second).path("accept").path("verdict").asString()).as("the stored row, not the post").isEqualTo("reject");
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
        assertThat(query("SELECT verdict FROM accepts WHERE pr = 7")).isEqualTo("reject");
        assertThat(json(accepts(SUBMIT_KEY, "?pr=7&sha=" + SHA_A).body()).get(0).path("verdict").asString()).isEqualTo("reject");
    }

    @Test
    void anAcceptThenAReject_servesTheAccept() throws Exception {
        assertThat(post(ADMIN_KEY, body(7, SHA_A, "accept")).statusCode()).as("control: the first post").isEqualTo(201);

        var second = post(ADMIN_KEY, body(7, SHA_A, "reject"));

        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(json(accepts(SUBMIT_KEY, "?pr=7&sha=" + SHA_A).body()).get(0).path("verdict").asString()).isEqualTo("accept");
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
    }

    @Test
    void theSameVerdictAgain_is200Exists_andWritesNothing() throws Exception {
        assertThat(post(ADMIN_KEY, body(7, SHA_A, "accept")).statusCode()).as("control: the first post").isEqualTo(201);
        var before = query("SELECT accepted_at::text || reviewer FROM accepts");

        var again = post(ADMIN_KEY, body(7, SHA_A, "accept").replace("rev-1", "rev-2"));

        assertThat(again.statusCode()).as(again.body()).isEqualTo(200);
        assertThat(answer(again).path("outcome").asString()).as(again.body()).isEqualTo("exists");
        assertThat(answer(again).path("accept").path("by").asString()).as("the stored row is returned").isEqualTo("rev-1");
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
        assertThat(query("SELECT accepted_at::text || reviewer FROM accepts")).as("the stored row is untouched").isEqualTo(before);
    }
}
