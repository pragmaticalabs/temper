package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.SUBMIT_KEY;

/// The router must not read a POST on a ticket path as the submit route (found by lane-s3-q: `POST /api/v1/tickets/<id>` answered
/// `200`). Breaking input: a POST with a submit body to `/api/v1/tickets/<id>` and to `/api/v1/tickets/<anything>`, with an
/// existing ticket and without one. Each answers `404` or `405` and writes no row; the cancel route (`POST .../<id>/cancel`) still
/// answers `200` and the submit route (`POST /api/v1/tickets`) still answers `200`, so a route that refuses everything cannot pass.
class PostOnTicketPathRefusedHttpTest extends SubmitTestBase {
    @Test
    void post_onATicketPathThatIsNotCancel_isRefusedAndWritesNoRow() throws Exception {
        host("h1", "ACTIVE", 64, "now()");

        var id = idOf(submit(raw(4)));
        var body = body(raw(8), BUNDLE, Option.none(), "v1");

        for (var path : List.of("/api/v1/tickets/" + id, "/api/v1/tickets/anything", "/api/v1/tickets/" + id + "/")) {
            var response = harness.postJson(path, SUBMIT_KEY, body);

            assertThat(response.statusCode()).as(path + " " + response.body()).isIn(404, 405);
        }

        assertThat(tickets()).isEqualTo(1);
    }

    @Test
    void post_cancelAndSubmitRoutes_stillAnswer() throws Exception {
        host("h1", "ACTIVE", 64, "now()");

        var submitted = submit(raw(4));
        var cancelled = harness.post("/api/v1/tickets/" + idOf(submitted) + "/cancel?lane=" + LANE, SUBMIT_KEY);

        assertThat(submitted.statusCode()).as(submitted.body()).isEqualTo(200);
        assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
    }
}
