package org.pragmatica.temper.v2.temperd.tickets;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;

import org.junit.jupiter.api.Test;

import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;
import static org.assertj.core.api.Assertions.assertThat;


/// Design 3.1 (`submit`, a refusal -> `SEALED(REFUSED)`), reversing the old guess "a refusal writes no row". Breaking input: a refused
/// submit that leaves nothing to GET. A submit the protocol refuses (VR4) or the fleet cannot hold (F14) is answered `422` naming the
/// ticket it sealed; `GET` of that id shows `SEALED` with verdict `REFUSED(<reason>)` and its cause, no spec; the list includes it
/// (under the list's lane, state and `since` filters); it is never a `tickets` row, so it is never offered. MARKED GUESS: the budget
/// refusals carry `budget-over-score-bound`; a body that does not parse, a source not held and a pin to an unknown host seal nothing.
class SubmitRefusalSealsHttpTest extends SubmitTestBase {
    private static final Pattern TICKET = Pattern.compile("ticket ([0-9a-z-]+)");

    @Test
    void submit_specTheProtocolRefuses_isSealedRefusedWithItsReason() throws Exception {
        var refused = submit(whitespaceGoal());
        var served = json(harness.get("/api/v1/tickets/" + sealedId(refused), SUBMIT_KEY).body());

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(422);
        assertThat(served.get("state").asString()).isEqualTo("SEALED");
        assertThat(served.get("verdict").asString()).isEqualTo("REFUSED(whitespace-argument)");
        assertThat(served.get("cause").asString()).isEqualToIgnoringCase("refused");
        assertThat(served.get("lane").asString()).isEqualTo(LANE);
        assertThat(absent(served, "spec")).isTrue();
    }

    @Test
    void submit_budgetAboveEveryHost_isSealedRefusedWithTheBudgetReason() throws Exception {
        host("h1", "ACTIVE", 8, "now()");
        var refused = submit(raw(16));
        var served = json(harness.get("/api/v1/tickets/" + sealedId(refused), SUBMIT_KEY).body());

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(422);
        assertThat(refused.body()).contains("exceeds");
        assertThat(served.get("state").asString()).isEqualTo("SEALED");
        assertThat(served.get("verdict").asString()).isEqualTo("REFUSED(budget-over-score-bound)");
    }

    @Test
    void submit_refused_isNeverATicketRow_soNeverOffered() throws Exception {
        host("h1", "ACTIVE", 8, "now()");
        var refused = submit(whitespaceGoal());

        assertThat(sealedId(refused)).isNotBlank();
        assertThat(tickets()).isZero();
        assertThat(harness.queryString("SELECT count(*) FROM tickets WHERE state <> 'SEALED'")).isEqualTo("0");
    }

    @Test
    void list_includesTheRefusal_underLaneStateAndSinceFilters() throws Exception {
        var id = sealedId(submit(whitespaceGoal()));

        assertThat(ids(harness.get("/api/v1/tickets", SUBMIT_KEY))).containsExactly(id);
        assertThat(ids(harness.get("/api/v1/tickets?lane=" + LANE + "&state=SEALED&since=2020-01-01T00:00:00Z",
                                   SUBMIT_KEY))).containsExactly(id);
        assertThat(ids(harness.get("/api/v1/tickets?state=WAITING", SUBMIT_KEY))).isEmpty();
        assertThat(ids(harness.get("/api/v1/tickets?lane=other-lane", SUBMIT_KEY))).isEmpty();
        assertThat(ids(harness.get("/api/v1/tickets?since=2999-01-01T00:00:00Z",
                                   SUBMIT_KEY))).isEmpty();
    }

    @Test
    void submit_bodyThatDoesNotParse_sealsNothing() throws Exception {
        var refused = submitBody("{not json");

        assertThat(refused.statusCode()).isEqualTo(400);
        assertThat(refusals()).isEqualTo("0");
    }

    @Test
    void submit_sourceNotHeld_sealsNothing() throws Exception {
        var refused = harness.postJson("/api/v1/tickets",
                                       SUBMIT_KEY,
                                       body(raw(1), "c".repeat(64), Option.none(), "v1"));

        assertThat(refused.statusCode()).isEqualTo(422);
        assertThat(refusals()).isEqualTo("0");
    }

    @Test
    void submit_accepted_sealsNothing() throws Exception {
        host("h1", "ACTIVE", 8, "now()");
        assertThat(submit(raw(1)).statusCode()).isEqualTo(200);
        assertThat(refusals()).isEqualTo("0");
    }

    private String refusals() throws Exception {
        return harness.queryString("SELECT count(*) FROM refusals");
    }

    private static RawSpec whitespaceGoal() {
        return RawSpec.rawSpec("pragmaticalabs/temper",
                               SHA,
                               "build",
                               List.of("verify -DskipITs"),
                               List.of(),
                               List.of(),
                               Option.none(),
                               1,
                               false,
                               List.of(),
                               false,
                               "host",
                               Option.none());
    }

    private static String sealedId(HttpResponse<String> refused) {
        var found = TICKET.matcher(refused.body());

        assertThat(found.find()).as("the 422 names the ticket it sealed: %s", refused.body()).isTrue();

        return TicketId.ticketId(found.group(1)).unwrap().value();
    }

    private static List<String> ids(HttpResponse<String> response) {
        var ids = new ArrayList<String>();

        json(response.body()).forEach(row -> ids.add(row.get("id").asString()));

        return ids;
    }
}
