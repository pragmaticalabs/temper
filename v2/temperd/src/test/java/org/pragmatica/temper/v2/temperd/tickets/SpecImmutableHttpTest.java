package org.pragmatica.temper.v2.temperd.tickets;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.SUBMIT_KEY;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.json;

/// VR1 through HTTP, against a real PostgreSQL (S3.md `SpecImmutableTest`; the core's own is `SpecImmutableCoreTest`). Breaking
/// input: anything after the submit that could change the spec of a ticket. The `spec` column read back after a cancel of the
/// ticket, after another submit, and after a request to rewrite it (no route accepts one: the POST is refused 4xx) equals the column
/// right after the submit,
/// byte for byte, and the ticket is served with the spec that was submitted (its budget `b` too).
class SpecImmutableHttpTest extends SubmitTestBase {
    private static final String SPEC_OF = "SELECT spec::text FROM tickets WHERE id = '";

    @Test
    void spec_afterCancelAnotherSubmitAndARewriteRequest_isTheSpecOfTheSubmit() throws Exception {
        host("h1", "ACTIVE", 64, "now()");

        var id = idOf(submit(raw(4)));
        var stored = harness.queryString(SPEC_OF + id + "'");

        harness.post("/api/v1/tickets/" + id + "/cancel?lane=" + LANE, SUBMIT_KEY);
        submit(raw(Option.some(8), 1, true));

        var rewrite = harness.postJson("/api/v1/tickets/" + id, SUBMIT_KEY, body(raw(16), BUNDLE, Option.none(), "v1"));
        var served = json(harness.get("/api/v1/tickets/" + id, SUBMIT_KEY).body());

        assertThat(rewrite.statusCode()).isBetween(400, 499);
        assertThat(harness.queryString(SPEC_OF + id + "'")).isEqualTo(stored);
        assertThat(served.get("state").asString()).isEqualTo("SEALED(CANCELLED)");
        assertThat(served.get("spec")).isEqualTo(json(ProtocolJson.mapper().writeAsString(Spec.parse(raw(4), 1L<< 50).unwrap()).unwrap()));
        assertThat(served.get("budget").asLong()).isEqualTo(4 * GIB);
    }
}
