package org.pragmatica.temper.v2.temperd.fleet;

import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Invariant (CTO C-V228-R2, C-V234-R2): the CONTROLLER bounds the agent's `local_alarms[]` at poll intake, the agent's own cap
/// (16 lines of 200 characters) is not the enforcer. Breaking input: a hostile agent that sends more alarms than the bound, or one
/// wider than it. The poll is refused `400` naming the bound, and NOTHING of it is stored (the host's report and answer count stay
/// as they were), so one agent key cannot grow the report row or flood the journal on every alarms read. The transport's own cap
/// (`max_content_length`, 64 MiB) is not the enforcer either: the bodies here are inside it. The poll route renders the refusal's cause text as the `400` problem `detail` (#238), so the body names the
/// bound: the measure, what was found and the limit, pinned here by the exact detail. The cause itself is pinned in
/// `LocalAlarmsBoundCoreTest`; that THIS bound is what refuses here is pinned by the two accepted cases at exactly 64 alarms of 200
/// characters and at the agent's own 16 of 200, beside the refused ones one over.
class LocalAlarmsBoundedAtIntakeHttpTest extends FleetTestBase {
    private static final int COUNT_LIMIT = 64;
    private static final int WIDTH_LIMIT = 200;
    private static final String STATE = "SELECT answer_seq || '/' || coalesce(report::text, 'none') FROM hosts WHERE name = '" + HOST_B + "'";

    private static List<String> alarms(int count, int width) {
        return Collections.nCopies(count, "a".repeat(width));
    }

    private static String outOfBound(String what, long found, long limit) {
        return "The poll's local alarms are out of bound: " + what + " is " + found + ", over the limit of " + limit;
    }

    private void refused(List<String> alarms, String detail) throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_B, 5, 1000);
        var before = query(STATE);

        var response = poll(HOST_B, pollWith(1000, alarms));

        assertThat(response.statusCode()).as("body: " + response.body()).isEqualTo(400);
        assertThat(json(response.body()).path("detail").asString("")).as("the problem detail names the bound, body: " + response.body())
                                                                     .isEqualTo(detail);
        assertThat(query(STATE)).as("nothing of the poll is stored").isEqualTo(before);
    }

    @Test
    void tenThousandKiBAlarms_areRefused_nothingStored() throws Exception {
        refused(alarms(10_000, 1 << 10), outOfBound("count", 10_000, COUNT_LIMIT));
    }

    @Test
    void anAlarmOfOneMiB_isRefused_nothingStored() throws Exception {
        refused(alarms(3, 1 << 20), outOfBound("widest alarm in characters", 1 << 20, WIDTH_LIMIT));
    }

    @Test
    void anAlarmOneCharacterOverTheWidth_isRefused() throws Exception {
        refused(alarms(1, WIDTH_LIMIT + 1), outOfBound("widest alarm in characters", WIDTH_LIMIT + 1, WIDTH_LIMIT));
    }

    @Test
    void oneAlarmOverTheCount_isRefused() throws Exception {
        refused(alarms(COUNT_LIMIT + 1, 8), outOfBound("count", COUNT_LIMIT + 1, COUNT_LIMIT));
    }

    @Test
    void alarmsAtBothBounds_areAccepted_andStored_aPin() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_B, 5, 1000);

        var response = poll(HOST_B, pollWith(1000, alarms(COUNT_LIMIT, WIDTH_LIMIT)));

        assertThat(response.statusCode()).as("body: " + response.body()).isEqualTo(200);
        assertThat(query("SELECT jsonb_array_length(report->'local_alarms') FROM hosts WHERE name = '" + HOST_B + "'")).isEqualTo(String.valueOf(COUNT_LIMIT));
    }

    @Test
    void theAgentsOwnCap_sixteenLinesOf200_isAccepted_aPin() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_B, 5, 1000);

        var response = poll(HOST_B, pollWith(1000, IntStream.range(0, 16).mapToObj(at -> "x".repeat(WIDTH_LIMIT)).toList()));

        assertThat(response.statusCode()).isEqualTo(200);
    }
}
