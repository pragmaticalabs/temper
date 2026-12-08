package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// A pin, not a red-first test (C-LOGLANE v261 round 2): `GET /api/v1/tickets/{id}/log` parses the id with `TicketId` before the answer table,
/// so an id that is not 12 characters of `[0-9a-z]` is refused there and never reaches row 1 (a 404 `unknown-ticket`). The refusal today is
/// the ticket GET's and cancel's own: the typed cause goes to the default mapper, `500` naming `Not a ticket id: <raw>` (guess G9 of the PR body;
/// #255 turns all three routes into a `400`, and this test moves with it). A route that skipped the parse would answer something else.
/// C-LOG-MALFORMED-ID: the 500 pin stays ENABLED as a tripwire (its failure message names the 400 test to enable); the 400 is its own test,
/// disabled until #255, which enables it and deletes the pin.
class TicketLogMalformedIdTest extends TicketLogTestBase {
    private static final List<String> MALFORMED = List.of("short", "TOOLONGTOOLONG0", "UPPERCASE000", "with-dash-id0", "toolongtoolo0");
    private static final String THE_400_TEST = "aMalformedId_is400_andTheBodyEchoesOnlyACappedEscapedId";
    /// 300 characters of percent-encoded markup (`<b>"x"&</b>`), so a body that echoed the id unescaped or uncapped is visible.
    private static final String MARKUP_ID = "%3Cb%3E%22x%22%26%3C%2Fb%3E".repeat(30);
    private static final int ECHO_CAP = 64;

    @Test
    void aMalformedId_isRefusedByTheIdParse_notAnsweredAsAnUnknownTicket() throws Exception {
        for (var id : MALFORMED) {
            var answer = log(id);

            assertThat(answer.statusCode()).as("#255 moves this to 400: enable " + THE_400_TEST + " (" + id + ")").isEqualTo(500);
            assertThat(answer.body()).as(id).contains("Not a ticket id: " + id).doesNotContain("unknown-ticket");
        }
    }

    @Disabled("#255 enables this and deletes the 500 pin")
    @Test
    void aMalformedId_is400_andTheBodyEchoesOnlyACappedEscapedId() throws Exception {
        var answer = log(MARKUP_ID);

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).as("no raw markup in the body").doesNotContain("<", ">", "\"");
        assertThat(answer.body()).as("the id is not echoed past the cap").doesNotContain(MARKUP_ID.substring(0, ECHO_CAP * 3));
    }

    @Test
    void aWellFormedUnknownId_isStillRowOne() throws Exception {
        var answer = log("nosuch000000");

        assertThat(answer.statusCode()).isEqualTo(404);
        assertThat(answer.body()).contains("unknown-ticket");
    }
}
