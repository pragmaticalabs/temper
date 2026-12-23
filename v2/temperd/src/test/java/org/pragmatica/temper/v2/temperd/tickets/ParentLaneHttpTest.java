package org.pragmatica.temper.v2.temperd.tickets;

import java.net.http.HttpResponse;
import java.util.stream.IntStream;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// #553 slice 5: a job sent under a group lane (`prove-<sha>`) names the lane that asked for it as its parent. The parent sets its priority, lists it and may
/// cancel it; a submit without one (absent or `null`) behaves as before. MARKED GUESS: a refused submit keeps its parent too and is listed under it.
class ParentLaneHttpTest extends SubmitTestBase {
    private static final String GROUP = "prove-0123";

    @Test
    void submit_withAParent_takesTheParentLanesPriority() throws Exception {
        priority(LANE, 7);
        priority(GROUP, 3);

        var id = submittedUnder(GROUP, "\"" + LANE + "\"");

        assertThat(served(id).get("priority").asInt()).isEqualTo(7);
    }

    @Test
    void submit_withNoOrANullParent_takesItsOwnLanesPriority_andCarriesNone() throws Exception {
        priority(LANE, 7);
        priority(GROUP, 3);

        var absent = submittedUnder(GROUP, Option.none());
        var nulled = submittedUnder(GROUP, "null");

        assertThat(List.of(served(absent).get("priority").asInt(), served(nulled).get("priority").asInt())).containsExactly(3, 3);
        assertThat(List.of(parentOf(served(absent)), parentOf(served(nulled)))).containsExactly("none", "none");
    }

    @Test
    void show_andTheGroupsList_carryTheParent() throws Exception {
        var id = submittedUnder(GROUP, "\"" + LANE + "\"");

        assertThat(parentOf(served(id))).isEqualTo(LANE);
        assertThat(parentOf(listed(GROUP).get(0))).isEqualTo(LANE);
    }

    @Test
    void list_ofTheParentLane_holdsItsOwnAndItsChildren_eachOnce() throws Exception {
        var own = submittedUnder(LANE, Option.none());
        var child = submittedUnder(GROUP, "\"" + LANE + "\"");
        var both = submittedUnder(LANE, "\"" + LANE + "\"");
        submittedUnder("lane-b", Option.none());

        assertThat(idsOf(listed(LANE))).containsExactly(own, child, both);
    }

    @Test
    void cancel_byTheParentLane_isAccepted() throws Exception {
        var id = submittedUnder(GROUP, "\"" + LANE + "\"");

        var response = cancel(id, LANE);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(served(id).get("state").asString()).isEqualTo("SEALED(CANCELLED)");
    }

    @Test
    void cancel_byAThirdLane_isRefused_namesTheTicketsLane_andChangesNothing() throws Exception {
        var id = submittedUnder(GROUP, "\"" + LANE + "\"");

        var response = cancel(id, "lane-c");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
        assertThat(response.body()).contains(GROUP);
        assertThat(served(id).get("state").asString()).isEqualTo("WAITING");
    }

    @Test
    void submit_withAnEmptyParent_isRefused400_andNothingIsStored() throws Exception {
        var response = submitUnder(GROUP, Option.some("\"\""));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(tickets()).isZero();
    }

    @Test
    void submit_withAnEmptyLane_isRefused400_andNothingIsStored() throws Exception {
        var response = submitUnder("", Option.none());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(tickets()).isZero();
    }

    @Test
    void submit_refused_withAParent_isListedUnderTheParent() throws Exception {
        host("h1", "ACTIVE", 8, "now()");
        var response = submitBody(under(body(raw(16), BUNDLE, Option.none()), GROUP, Option.some("\"" + LANE + "\"")));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(422);
        assertThat(listed(LANE)).hasSize(1);
        assertThat(parentOf(listed(LANE).get(0))).isEqualTo(LANE);
    }

    /// `body` with `lane` and, when given, the JSON text of `parent`.
    private static String under(String body, String lane, Option<String> parent) {
        var moved = body.replace("\"lane\":\"" + LANE + "\"", "\"lane\":\"" + lane + "\"")
                        .replace(",\"parent\":null", "");

        return parent.map(value -> "{\"parent\":" + value + "," + moved.substring(1))
                     .or(moved);
    }

    private HttpResponse<String> submitUnder(String lane, Option<String> parent) throws Exception {
        return submitBody(under(body(raw(Option.some(1), 1, true), BUNDLE, Option.none()), lane, parent));
    }

    private String submittedUnder(String lane, String parent) throws Exception {
        return submittedUnder(lane, Option.some(parent));
    }

    private String submittedUnder(String lane, Option<String> parent) throws Exception {
        if (tickets() == 0) {
            host("h1", "ACTIVE", 8, "now()");
        }

        var response = submitUnder(lane, parent);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);

        return idOf(response);
    }

    private void priority(String lane, int value) throws Exception {
        harness.executeInSchema("INSERT INTO lane_prio(lane, priority) VALUES ('" + lane + "', " + value + ")");
    }

    private JsonNode served(String id) throws Exception {
        return json(harness.get("/api/v1/tickets/" + id, SUBMIT_KEY).body());
    }

    private List<JsonNode> listed(String lane) throws Exception {
        var rows = json(harness.get("/api/v1/tickets?lane=" + lane, SUBMIT_KEY).body());

        return IntStream.range(0, rows.size())
                        .mapToObj(rows::get)
                        .toList();
    }

    private static List<String> idsOf(List<JsonNode> rows) {
        return rows.stream()
                   .map(row -> row.get("id").asString())
                   .toList();
    }

    private static String parentOf(JsonNode row) {
        return row.hasNonNull("parent")
               ? row.get("parent").asString()
               : "none";
    }

    private HttpResponse<String> cancel(String id, String lane) throws Exception {
        return harness.post("/api/v1/tickets/" + id + "/cancel?lane=" + lane, SUBMIT_KEY);
    }
}
