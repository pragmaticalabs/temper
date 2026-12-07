package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// A pin, not a red-first test (C-LOGLANE v261 round 2): `GET /api/v1/tickets/{id}/log` parses the id with `TicketId` before the answer table,
/// so an id that is not 12 characters of `[0-9a-z]` is refused there and never reaches row 1 (a 404 `unknown-ticket`). The refusal today is
/// the ticket GET's and cancel's own: the typed cause goes to the default mapper, `500` naming `Not a ticket id: <raw>` (guess G9 of the PR body;
/// #255 turns all three routes into a `400`, and this test moves with it). A route that skipped the parse would answer something else.
class TicketLogMalformedIdTest extends TicketLogTestBase {
    private static final List<String> MALFORMED = List.of("short", "TOOLONGTOOLONG0", "UPPERCASE000", "with-dash-id0", "toolongtoolo0");

    @Test
    void aMalformedId_isRefusedByTheIdParse_notAnsweredAsAnUnknownTicket() throws Exception {
        for (var id : MALFORMED) {
            var answer = log(id);

            assertThat(answer.statusCode()).as(id).isEqualTo(500);
            assertThat(answer.body()).as(id).contains("Not a ticket id: " + id).doesNotContain("unknown-ticket");
        }
    }

    @Test
    void aWellFormedUnknownId_isStillRowOne() throws Exception {
        var answer = log("nosuch000000");

        assertThat(answer.statusCode()).isEqualTo(404);
        assertThat(answer.body()).contains("unknown-ticket");
    }
}
