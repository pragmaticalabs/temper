package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ShapeKey;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// The small slot's forecast at the submit: `slot_small` from the median run time of the shape, or from the spec when there is none.
class SmallSlotSubmitHttpTest extends SubmitTestBase {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "299 | true",
        "300 | false",
        "100,500 | false",
        "100,498 | true",
        "1,1,1,1,1,1,1,1,1,1,900,900,900,900,900,900,900,900,900,900 | false"})
    void theMedianOfTheRunsOfTheShape_decides(String seconds, boolean small) throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var runs = seconds.split(",");

        for (var run = 0; run < runs.length; run++) {
            pastRun("past000000%02d".formatted(run), raw(4), runs[run], run + 1);
        }

        assertThat(column(idOf(submit(raw(4))), "slot_small")).isEqualTo("" + small);
    }

    /// Twenty short runs, and an older long one that would tip the median of twenty-one if it were read.
    @Test
    void onlyTheNewestTwentyRuns_count() throws Exception {
        host("h1", "ACTIVE", 64, "now()");

        for (var run = 0; run < 10; run++) {
            pastRun("shrt000000%02d".formatted(run), raw(4), "299", run + 1);
            pastRun("long000000%02d".formatted(run), raw(4), "300", run + 11);
        }
        pastRun("past00000001", raw(4), "900", 100);

        assertThat(column(idOf(submit(raw(4))), "slot_small")).isEqualTo("true");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "test-compile | '' | '' | 4 | true",
        "verify       | '' | '' | 4 | false",
        "verify       | A,B,C | '' | 6 | true",
        "verify       | A,B,C,D | '' | 4 | false",
        "verify       | A  | BIT | 4 | false",
        "test-compile | '' | '' | 7 | false"})
    void withoutHistory_theSpecDecides(String goal, String tests, String its, int memGiB, boolean small) throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var spec = RawSpec.rawSpec("pragmaticalabs/temper", TemperdHarness.SHA, "build", List.of(goal), names(tests), names(its),
                                   Option.some(memGiB), 1, false, List.of(), false, "host", Option.none());

        assertThat(column(idOf(submit(spec)), "slot_small")).isEqualTo("" + small);
    }

    @Test
    void anExclusiveBuild_isNeverSmall() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var spec = RawSpec.rawSpec("pragmaticalabs/temper", TemperdHarness.SHA, "build", List.of("test-compile"), List.of(), List.of(),
                                   Option.some(4), 1, false, List.of(), true, "host", Option.none());

        assertThat(column(idOf(submit(spec)), "slot_small")).isEqualTo("false");
    }

    @Test
    void anUnreadableHistory_givesNoSlot_andTheSubmitSucceeds() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        harness.executeInSchema("ALTER TABLE tickets RENAME COLUMN run_seconds TO run_gone");
        var spec = RawSpec.rawSpec("pragmaticalabs/temper", TemperdHarness.SHA, "build", List.of("test-compile"), List.of(), List.of(),
                                   Option.some(4), 1, false, List.of(), false, "host", Option.none());

        assertThat(column(idOf(submit(spec)), "slot_small")).isEqualTo("false");
    }

    private static List<String> names(String list) {
        return list.isEmpty()
               ? List.of()
               : List.of(list.split(","));
    }

    /// An ended run of the shape of `raw` that took `seconds`, `minutesAgo` minutes ago.
    private void pastRun(String id, RawSpec raw, String seconds, int minutesAgo) throws Exception {
        var shape = ShapeKey.shapeKey(Spec.parse(raw, 64 * GIB).unwrap()).text().replace("'", "''");

        harness.executeInSchema("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state,"
                                + " state_detail, shape_key, run_seconds, run_use, run_ended_at) VALUES ('" + id + "', '{}'::jsonb, 5, now(), now(),"
                                + " 1, 'source', 0, 'PAST', '{}'::jsonb, '" + shape + "', " + seconds + ", 1, now() - interval '" + minutesAgo
                                + " minutes')");
    }

    private String column(String id, String name) throws Exception {
        return harness.queryString("SELECT coalesce(" + name + "::text, 'none') FROM tickets WHERE id = '" + id + "'");
    }
}
