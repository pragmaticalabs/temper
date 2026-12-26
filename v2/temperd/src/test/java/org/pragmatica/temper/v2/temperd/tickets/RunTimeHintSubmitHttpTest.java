package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ShapeKey;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import tools.jackson.databind.JsonNode;

import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.json;
import static org.assertj.core.api.Assertions.assertThat;

/// temper#625: the submit answer carries `usual_run` when the median run time of the shape is above 70 % of the run deadline.
class RunTimeHintSubmitHttpTest extends SubmitTestBase {
    /// The submit under test asks a run deadline of 6000 s, so the threshold is 4200 s.
    private static final int DEADLINE = 6_000;

    @BeforeEach
    void activeHost() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
    }

    @Test
    void aMedianAboveTheThreshold_isAnsweredWithBothNumbers() throws Exception {
        passed("past00000001", 4_201, 1);

        var usual = usualRun();

        assertThat(usual.get("median_seconds").asLong()).isEqualTo(4_201);
        assertThat(usual.get("deadline_seconds").asLong()).isEqualTo(DEADLINE);
        assertThat(usual.get("at_least").asBoolean()).isFalse();
    }

    @Test
    void aMedianAtTheThreshold_isAnsweredWithoutAHint() throws Exception {
        passed("past00000001", 4_200, 1);

        assertThat(usualRun()).isNull();
    }

    @Test
    void aShapeWithoutAStoredRun_isAnsweredWithoutAHint() throws Exception {
        assertThat(usualRun()).isNull();
    }

    @Test
    void timedOutRunsAlone_countAsTheirDeadlines() throws Exception {
        timedOut("past00000001", 4_500, 1);
        timedOut("past00000002", 4_700, 2);

        var usual = usualRun();

        assertThat(usual.get("median_seconds").asLong()).isEqualTo(4_600);
        assertThat(usual.get("at_least").asBoolean()).isTrue();
    }

    /// The middle run of three ran to its end: the longer timed-out one does not make the median a lower bound.
    @Test
    void aTimedOutRunAboveTheMiddle_leavesTheMedianExact() throws Exception {
        passed("past00000001", 4_300, 1);
        passed("past00000002", 4_500, 2);
        timedOut("past00000003", 4_600, 3);

        var usual = usualRun();

        assertThat(usual.get("median_seconds").asLong()).isEqualTo(4_500);
        assertThat(usual.get("at_least").asBoolean()).isFalse();
    }

    /// With four runs the median is between the second and the third, and the third timed out.
    @Test
    void aTimedOutRunAmongTheMiddleTwo_makesTheMedianAtLeast() throws Exception {
        passed("past00000001", 4_300, 1);
        passed("past00000002", 4_500, 2);
        timedOut("past00000003", 4_600, 3);
        timedOut("past00000004", 4_600, 4);

        var usual = usualRun();

        assertThat(usual.get("median_seconds").asLong()).isEqualTo(4_550);
        assertThat(usual.get("at_least").asBoolean()).isTrue();
    }

    /// The small slot reads finished runs only: a timed-out run of 6000 s does not take the slot from a short shape.
    @Test
    void timedOutRuns_doNotChangeWhatTheSmallSlotDecides() throws Exception {
        passed("past00000001", 100, 1);
        timedOut("past00000002", DEADLINE, 2);
        timedOut("past00000003", DEADLINE, 3);

        var id = idOf(submit(asked()));

        assertThat(harness.queryString("SELECT slot_small::text FROM tickets WHERE id = '" + id + "'")).isEqualTo("true");
    }

    @Test
    void anUnreadableHistory_isAnsweredWithoutAHint_andTheSubmitSucceeds() throws Exception {
        passed("past00000001", 5_000, 1);
        harness.executeInSchema("ALTER TABLE tickets RENAME COLUMN run_seconds TO run_gone");

        assertThat(usualRun()).isNull();
    }

    private static RawSpec asked() {
        return spec(DEADLINE);
    }

    private static RawSpec spec(int deadline) {
        return RawSpec.rawSpec("pragmaticalabs/temper", TemperdHarness.SHA, "build", List.of("verify"), List.of(), List.of(),
                               Option.some(4), 1, false, List.of(), false, "host", Option.some(deadline));
    }

    /// The `usual_run` of the answer to a submit that must succeed, null when it has none.
    private JsonNode usualRun() throws Exception {
        var response = submit(asked());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);

        var answer = json(response.body());

        return answer.hasNonNull("usual_run")
               ? answer.get("usual_run")
               : null;
    }

    private void passed(String id, int seconds, int minutesAgo) throws Exception {
        pastRun(id, DEADLINE, "" + seconds, "PASSED", minutesAgo);
    }

    private void timedOut(String id, int deadline, int minutesAgo) throws Exception {
        pastRun(id, deadline, "NULL", "FAILED(timeout)", minutesAgo);
    }

    private void pastRun(String id, int deadline, String seconds, String verdict, int minutesAgo) throws Exception {
        var parsed = Spec.parse(spec(deadline), 64 * GIB).unwrap();
        var json = ProtocolJson.mapper().writeAsString(parsed).unwrap().replace("'", "''");
        var shape = ShapeKey.shapeKey(parsed).text().replace("'", "''");

        harness.executeInSchema("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state,"
                                + " state_detail, shape_key, run_seconds, run_use, run_ended_at) VALUES ('" + id + "', '" + json
                                + "'::jsonb, 5, now(), now(), 1, 'source', 0, 'PAST', '{\"verdict\":\"" + verdict + "\"}'::jsonb, '"
                                + shape + "', " + seconds + ", 1, now() - interval '" + minutesAgo + " minutes')");
    }
}
