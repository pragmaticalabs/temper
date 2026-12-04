package org.pragmatica.temper.v2.temperd.gate;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// G3: the post is the `admin` role's, the get is the `submit` role's; no other key does either, and a refused post writes nothing.
/// MARKED GUESS (limit): a route holds one role (the router's role policy is single), so the `admin` key, which carries only `admin`,
/// does not read; G3's "submit and admin" holds for a key that carries both roles.
class AcceptRouteRolesTest extends GateTestBase {
    @Test
    void thePost_isTheAdminKeysOnly() throws Exception {
        assertThat(post(ADMIN_KEY, body(7, SHA_A, "accept")).statusCode()).as("control: the admin key").isEqualTo(201);

        for (var key : List.of(SUBMIT_KEY, AGENT_KEY, TUNNEL_KEY, "no-such-key")) {
            assertThat(post(key, body(8, SHA_A, "accept")).statusCode()).as("key %s", key).isIn(401, 403);
        }
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
    }

    @Test
    void theGet_isTheSubmitKeysOnly() throws Exception {
        assertThat(accepts(SUBMIT_KEY, "?pr=7&sha=" + SHA_A).statusCode()).as("control: the submit key").isEqualTo(200);

        for (var key : List.of(AGENT_KEY, TUNNEL_KEY, "no-such-key")) {
            assertThat(accepts(key, "?pr=7&sha=" + SHA_A).statusCode()).as("key %s", key).isIn(401, 403);
        }
    }
}
