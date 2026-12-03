package org.pragmatica.temper.v2.temperd.tickets;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;

/// The submit's source guard (design 3.1, the `submit` row: "the source exists or is uploaded"): a source is a sha256 the blob store
/// holds. A submit naming one the store does not hold is refused with `422` and writes no row; one that names a held blob is accepted
/// and refreshes the blob's `last_ref_at` (the store's reference clock). An undecodable body is a `400`.
class SubmitSourceHttpTest extends SubmitTestBase {
    @Test
    void submit_sourceTheStoreDoesNotHold_isRefusedAndWritesNoRow() throws Exception {
        host("h1", "ACTIVE", 64, "now()");

        var refused = submitBody(body(raw(4), "c".repeat(64), Option.none(), "v1"));

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(422);
        assertThat(tickets()).isZero();
    }

    @Test
    void submit_heldSource_isAcceptedAndRefreshesItsLastRefAt() throws Exception {
        host("h1", "ACTIVE", 64, "now()");

        var accepted = submit(raw(4));

        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(200);
        assertThat(harness.queryString("SELECT (last_ref_at > now() - interval '1 hour')::text FROM blobs WHERE sha256 = '" + BUNDLE + "'"))
                .isEqualTo("true");
    }

    @Test
    void submit_bodyThatIsNotASubmit_isABadRequest() throws Exception {
        var refused = submitBody("{\"lane\": 5, \"nonsense\": true}");

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(400);
        assertThat(tickets()).isZero();
    }
}
