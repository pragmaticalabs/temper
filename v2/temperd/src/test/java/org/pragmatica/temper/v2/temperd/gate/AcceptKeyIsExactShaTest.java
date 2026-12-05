package org.pragmatica.temper.v2.temperd.gate;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// One commit has one key: the row at (7, A) is found by (7, A) and by nothing else; a 12-hex or upper-case spelling of the same commit,
/// on the post or the get, is a `400` and never a second row; another PR or another sha finds nothing.
class AcceptKeyIsExactShaTest extends GateTestBase {
    @Test
    void aRowIsFoundByItsExactKeyOnly() throws Exception {
        assertThat(post(ADMIN_KEY, body(7, SHA_A, "accept")).statusCode()).as("control: the row is written").isEqualTo(201);

        assertThat(json(accepts(SUBMIT_KEY, "?pr=7&sha=" + SHA_A).body()).size()).as("control: the exact key finds it").isEqualTo(1);
        var otherSha = accepts(SUBMIT_KEY, "?pr=7&sha=" + SHA_B);
        var otherPr = accepts(SUBMIT_KEY, "?pr=8&sha=" + SHA_A);

        assertThat(otherSha.statusCode()).isEqualTo(200);
        assertThat(json(otherSha.body()).size()).as("(7, B)").isZero();
        assertThat(otherPr.statusCode()).isEqualTo(200);
        assertThat(json(otherPr.body()).size()).as("(8, A)").isZero();
    }

    @Test
    void anAbbreviatedOrUpperCaseSha_isA400_onPostAndGet_andWritesNothing() throws Exception {
        assertThat(post(ADMIN_KEY, body(7, SHA_A, "accept")).statusCode()).as("control: the row is written").isEqualTo(201);

        for (var bad : List.of(SHA_A.substring(0, 12), SHA_A.toUpperCase(), SHA_A + "a", SHA_A.substring(1), "xyz")) {
            assertThat(post(ADMIN_KEY, body(7, bad, "reject")).statusCode()).as("post [%s]", bad).isEqualTo(400);
            assertThat(accepts(SUBMIT_KEY, "?pr=7&sha=" + bad).statusCode()).as("get [%s]", bad).isEqualTo(400);
        }
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
        assertThat(query("SELECT verdict FROM accepts")).isEqualTo("accept");
    }

    @Test
    void aBadPostBody_isA400_andWritesNothing() throws Exception {
        assertThat(post(ADMIN_KEY, body(7, SHA_A, "accept")).statusCode()).as("control: a good body").isEqualTo(201);

        for (var bad : List.of("", "not json", body(0, SHA_B, "accept"), body(7, SHA_B, "maybe"), body(7, SHA_B, "ACCEPT"),
                               body(7, SHA_B, "accept").replace("rev-1", " "), "{\"pr\":7}")) {
            assertThat(post(ADMIN_KEY, bad).statusCode()).as("body [%s]", bad).isEqualTo(400);
        }
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
    }

    @Test
    void aGetWithNoOrBadKeyParts_isA400() throws Exception {
        assertThat(accepts(SUBMIT_KEY, "?pr=7&sha=" + SHA_A).statusCode()).as("control").isEqualTo(200);

        for (var query : List.of("", "?pr=7", "?sha=" + SHA_A, "?pr=x&sha=" + SHA_A, "?pr=0&sha=" + SHA_A, "?pr=-1&sha=" + SHA_A)) {
            assertThat(accepts(SUBMIT_KEY, query).statusCode()).as("query [%s]", query).isEqualTo(400);
        }
    }
}
