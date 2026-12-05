package org.pragmatica.temper.v2.temperd.gate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// G3, every cell: each key (named by the role it carries) against each gate route is allowed or refused, and the expectation of every
/// cell comes from a literal copy of G3's table (`POST /accepts`: admin; `GET /accepts`: submit and admin), so a differing cell is red
/// whichever side drifted. An allowed cell answers its success status; a refused cell answers 401 or 403 and a refused post writes
/// nothing. The admin key reads without carrying the submit role (C-V210-ROLES): the role set is the route's, not a widened key's.
class AcceptRouteRolesTest extends GateTestBase {
    /// G3 as written, literal: the roles that may call each route.
    private static final Map<String, Set<String>> G3 = Map.of("POST", Set.of("admin"), "GET", Set.of("admin", "submit"));

    /// The sets as the routes declare them (once, at the route).
    private static final Map<String, Set<String>> DECLARED = Map.of("POST", GateRoutes.POST_ROLES, "GET", GateRoutes.GET_ROLES);

    /// Each role under test, with the key that carries exactly that role (and "none": a key the controller does not know).
    private static final Map<String, String> KEY_OF_ROLE = keys();

    private static Map<String, String> keys() {
        var keys = new LinkedHashMap<String, String>();

        keys.put("admin", ADMIN_KEY);
        keys.put("submit", SUBMIT_KEY);
        keys.put("agent", AGENT_KEY);
        keys.put("tunnel", TUNNEL_KEY);
        keys.put("none", "no-such-key");
        return keys;
    }

    @Test
    void everyRoleAgainstEveryGateRoute_isAllowedOrRefusedAsG3Says() throws Exception {
        long pr = 1;

        for (var route : G3.entrySet()) {
            for (var role : KEY_OF_ROLE.entrySet()) {
                var allowed = route.getValue().contains(role.getKey());
                var cell = route.getKey() + " /accepts by " + role.getKey();

                assertThat(DECLARED.get(route.getKey()).contains(role.getKey())).as("declared set, %s", cell).isEqualTo(allowed);
                var answered = route.getKey().equals("POST")
                               ? post(role.getValue(), body(pr++, SHA_A, "accept"))
                               : accepts(role.getValue(), "?pr=7&sha=" + SHA_A);

                if (allowed) {
                    assertThat(answered.statusCode()).as(cell).isEqualTo(route.getKey().equals("POST") ? 201 : 200);
                } else {
                    assertThat(answered.statusCode()).as(cell).isIn(401, 403);
                }
            }
        }
        assertThat(query("SELECT count(*) FROM accepts")).as("only the allowed posts wrote").isEqualTo("1");
    }
}
