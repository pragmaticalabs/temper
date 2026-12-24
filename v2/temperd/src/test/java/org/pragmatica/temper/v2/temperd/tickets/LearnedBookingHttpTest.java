package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ShapeKey;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// #576 at the submit: the learned booking is computed from the past runs of the shape and stored; a submit never fails for it.
class LearnedBookingHttpTest extends SubmitTestBase {
    /// 1.4 x 3 GiB, rounded up.
    private static final long LEARNED = Math.ceilDiv(3 * GIB * 14, 10);

    @Test
    void submit_withHistory_storesTheLearnedBooking_andBooksAskedByDefault() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        pastRun("past00000001", raw(8), "" + 3 * GIB, "now()");

        var id = idOf(submit(raw(8)));

        assertThat(column(id, "budget_learned")).isEqualTo("" + LEARNED);
        assertThat(column(id, "budget")).isEqualTo("" + 8 * GIB);
    }

    /// The highest use is on the oldest of the twenty, and every run has an end of its own, so a read in the other order learns another value.
    @Test
    void submit_readsTheNewestTwentyRunsThatAreEvidence() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        pastRun("past00000001", raw(8), "" + 5 * GIB, "now() - interval '2 hours'");

        for (var run = 0; run < 20; run++) {
            pastRun("evid000000%02d".formatted(run), raw(8), "" + (run == 19 ? 3 : 2) * GIB, "now() - interval '" + (run + 1) + " minutes'");
            pastRun("none000000%02d".formatted(run), raw(8), "NULL", "now()");
        }

        assertThat(column(idOf(submit(raw(Option.some(8), 1, true))), "budget_learned")).isEqualTo("" + LEARNED);
    }

    @Test
    void submit_afterOnlyAnIncompleteRun_learnsNothingSmall() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        incompleteRun("past00000001", "" + GIB / 2, "now()");

        assertThat(column(idOf(submit(raw(8))), "budget_learned")).isEqualTo("" + 8 * GIB);
    }

    @Test
    void incompleteRuns_pushNoCompletedRunOut() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        pastRun("past00000001", raw(8), "" + 3 * GIB, "now() - interval '2 hours'");

        for (var run = 0; run < 25; run++) {
            incompleteRun("stop000000%02d".formatted(run), "" + GIB, "now()");
        }

        assertThat(column(idOf(submit(raw(8))), "budget_learned")).isEqualTo("" + LEARNED);
    }

    @Test
    void anIncompleteRunThatUsedMore_raisesTheBooking() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        pastRun("past00000001", raw(8), "" + 3 * GIB, "now()");
        incompleteRun("stop00000001", "" + 5 * GIB, "now() - interval '1 hour'");

        assertThat(column(idOf(submit(raw(8))), "budget_learned")).isEqualTo("" + 7 * GIB);
    }

    @Test
    void anIncompleteRunOlderThanTheLastTwentyCompleted_isForgotten() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        incompleteRun("stop00000001", "" + 5 * GIB, "now() - interval '2 hours'");

        for (var run = 0; run < 20; run++) {
            pastRun("evid000000%02d".formatted(run), raw(8), "" + 3 * GIB, "now() - interval '1 hour'");
        }

        assertThat(column(idOf(submit(raw(8))), "budget_learned")).isEqualTo("" + LEARNED);
    }

    @Test
    void submit_whenTheHistoryCannotBeRead_booksAsked_andSucceeds() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        harness.executeInSchema("ALTER TABLE tickets RENAME COLUMN run_use TO run_gone");

        var id = idOf(submit(raw(8)));

        assertThat(column(id, "budget")).isEqualTo("" + 8 * GIB);
        assertThat(column(id, "budget_learned")).isEqualTo("none");
    }

    @Test
    void submit_twice_withAChangedHistory_stillDedups() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var first = idOf(submit(raw(8)));
        running(first, "h1");
        pastRun("past00000001", raw(8), "" + 3 * GIB, "now()");

        var second = submit(raw(8));

        assertThat(isDedup(second)).isTrue();
        assertThat(idOf(second)).isEqualTo(first);
    }

    /// The query reads every past run of the shape, not only the last twenty: 5000 runs of one shape among 30000 others, rows as wide as real
    /// ones. The test pins the index; the time is printed for the reader of the log, since a limit on it would fail on a busy host.
    @Test
    void theHistoryRead_usesTheIndex() throws Exception {
        pastRuns("'one' || n", "'the-shape'", 5000);
        pastRuns("'all' || n", "'shape-' || (n % 300)", 30000);
        harness.executeInSchema("ANALYZE tickets");

        var plan = harness.queryString("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + PastRuns.HIGHEST_USES.replace("?", "'the-shape'"));

        System.out.println("history read of 5000 runs: " + plan.replaceAll("\\s+", " "));
        assertThat(plan).contains("tickets_shape_runs");
    }

    @Test
    void submit_ofAnExec_storesNoLearnedBooking() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var exec = RawSpec.rawSpec("pragmaticalabs/temper", TemperdHarness.SHA, "exec", List.of("compile"), List.of(), List.of(),
                                   Option.some(2), 1, false, List.of(), false, "host", Option.none());

        assertThat(column(idOf(submit(exec)), "budget_learned")).isEqualTo("none");
    }

    @Test
    void modeOn_booksTheLearnedValue() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        pastRun("past00000001", raw(8), "" + 3 * GIB, "now()");
        mode("on");

        var id = idOf(submit(raw(8)));

        assertThat(column(id, "budget")).isEqualTo("" + LEARNED);
        assertThat(column(id, "budget_learned")).isEqualTo("" + LEARNED);
        assertThat(harness.get("/api/v1/tickets/" + id, TemperdHarness.SUBMIT_KEY).body()).contains("\"asked\":" + 8 * GIB);
    }

    @Test
    void modeShadow_booksAsked_andStoresTheLearnedValue() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        pastRun("past00000001", raw(8), "" + 3 * GIB, "now()");
        mode("shadow");

        var id = idOf(submit(raw(8)));

        assertThat(column(id, "budget")).isEqualTo("" + 8 * GIB);
        assertThat(column(id, "budget_learned")).isEqualTo("" + LEARNED);
        assertThat(harness.get("/api/v1/tickets/" + id, TemperdHarness.SUBMIT_KEY).body()).doesNotContain("\"asked\":" + 8 * GIB);
    }

    @Test
    void modeOff_booksAsked_andStoresNothing() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        pastRun("past00000001", raw(8), "" + 3 * GIB, "now()");
        mode("off");

        var id = idOf(submit(raw(8)));

        assertThat(column(id, "budget")).isEqualTo("" + 8 * GIB);
        assertThat(column(id, "budget_learned")).isEqualTo("none");
    }

    @Test
    void anUnreadableMode_booksAsked_andTheSubmitSucceeds() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        pastRun("past00000001", raw(8), "" + 3 * GIB, "now()");
        mode("on");
        harness.executeInSchema("ALTER TABLE booking_mode RENAME COLUMN mode TO mode_gone");

        assertThat(column(idOf(submit(raw(8))), "budget")).isEqualTo("" + 8 * GIB);
    }

    /// What was asked is what admission checks: a learned booking lets no ticket in that no host could run again at asked.
    @Test
    void modeOn_aTicketAskingMoreThanEveryHost_isStillRefused() throws Exception {
        host("h1", "ACTIVE", 6, "now()");
        pastRun("past00000001", raw(8), "" + 3 * GIB, "now()");
        mode("on");

        submit(raw(8));

        assertThat(harness.queryString("SELECT count(*) FROM tickets WHERE state <> 'PAST'")).isEqualTo("0");
    }

    @Test
    void submit_twice_withAChangedMode_stillDedups() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        pastRun("past00000001", raw(8), "" + 3 * GIB, "now()");
        var first = idOf(submit(raw(8)));
        running(first, "h1");
        mode("on");

        var second = submit(raw(8));

        assertThat(isDedup(second)).isTrue();
        assertThat(idOf(second)).isEqualTo(first);
    }

    private void mode(String mode) throws Exception {
        harness.executeInSchema("INSERT INTO booking_mode(mode, set_at) VALUES ('" + mode + "', now())");
    }

    private void pastRun(String id, RawSpec spec, String use, String endedAt) throws Exception {
        endedRun(id, spec, use, true, endedAt);
    }

    private void incompleteRun(String id, String use, String endedAt) throws Exception {
        endedRun(id, raw(8), use, false, endedAt);
    }

    /// A finished run of `spec`'s shape as the ingest leaves it: `use` and `endedAt` are SQL expressions.
    private void endedRun(String id, RawSpec spec, String use, boolean complete, String endedAt) throws Exception {
        var shape = ShapeKey.shapeKey(Spec.parse(spec, 1L << 50).unwrap()).text();

        harness.executeInSchema("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state,"
                                + " state_detail, shape_key, run_use, run_complete, run_ended_at) VALUES ('" + id + "', '{}'::jsonb, 5, now(), now(), 1,"
                                + " 'source', 0, 'PAST', '{}'::jsonb, '" + shape + "', " + use + ", " + complete + ", " + endedAt + ")");
    }

    /// `count` finished runs, one a minute, every tenth incomplete: `id` and `shape` are SQL expressions over the run's number `n`.
    private void pastRuns(String id, String shape, int count) throws Exception {
        harness.executeInSchema("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state,"
                                + " state_detail, shape_key, run_use, run_complete, run_ended_at) SELECT " + id
                                + ", jsonb_build_object('args', repeat(md5(n::text), 30)), 5, now(), now(), 1, 'source', 0, 'PAST', '{}'::jsonb, "
                                + shape + ", n, n % 10 <> 0, now() - n * interval '1 minute' FROM generate_series(1, " + count + ") n");
    }

    private String column(String id, String name) throws Exception {
        return harness.queryString("SELECT coalesce(" + name + "::text, 'none') FROM tickets WHERE id = '" + id + "'");
    }
}
