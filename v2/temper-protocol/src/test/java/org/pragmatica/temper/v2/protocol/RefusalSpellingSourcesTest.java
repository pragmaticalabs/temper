package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.pragmatica.temper.v2.protocol.spec.RefusalReason;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;


/// Every refusal spelling of `RefusalReason`, with the cause it names and the source that gives it (C-WP11-REFUSAL). The table is
/// the pin: renaming a spelling, removing one, or giving a constant another cause turns a row red. `disk-low` and
/// `net-isolated-unsupported` are the CTO's spellings for causes the design states without a text (AD9, gap-triage row 27);
/// `unknown-argument` and `no-phase-or-goal` have no source and stay marked guesses.
class RefusalSpellingSourcesTest {
    private record Row(String text, String constant, String cause, String source) {}

    private static final String DESIGN = "design-v2-r13";
    private static final String GAPS = "round2-inputs C-S2-WP3-GAPS G-c";
    private static final String GUESS = "MARKED GUESS: no source";

    private static final List<Row> TABLE = List.of(new Row("raw-selector",
                                                           "RAW_SELECTOR",
                                                           "a raw -Dtest or -Dit.test",
                                                           DESIGN + " VR4"),
                                                   new Row("raw-repo-local",
                                                           "RAW_REPO_LOCAL",
                                                           "a raw -Dmaven.repo.local",
                                                           DESIGN + " VR4, TK4"),
                                                   new Row("repeated-test-goal",
                                                           "REPEATED_TEST_GOAL",
                                                           "a repeated test goal",
                                                           DESIGN + " VR4 (#132)"),
                                                   new Row("whitespace-argument",
                                                           "WHITESPACE_ARGUMENT",
                                                           "an argument with whitespace",
                                                           DESIGN + " VR4"),
                                                   new Row("unknown-argument",
                                                           "UNKNOWN_ARGUMENT",
                                                           "an argument no row classifies",
                                                           GUESS),
                                                   new Row("no-phase-or-goal",
                                                           "NO_PHASE_OR_GOAL",
                                                           "a spec naming neither phase nor goal",
                                                           GUESS),
                                                   new Row("budget-over-score-bound",
                                                           "BUDGET_OVER_SCORE_BOUND",
                                                           "--mem above 0.75 of MemTotal",
                                                           DESIGN + " VR4"),
                                                   new Row("no-run-deadline",
                                                           "NO_RUN_DEADLINE",
                                                           "an offer with no run deadline",
                                                           GAPS),
                                                   new Row("exclusive-needs-empty-book",
                                                           "EXCLUSIVE_NEEDS_EMPTY_BOOK",
                                                           "an exclusive offer to a host with a job in its book",
                                                           GAPS + "; AD4"),
                                                   new Row("non-positive-budget",
                                                           "NON_POSITIVE_BUDGET",
                                                           "an offer budget of zero or less",
                                                           GAPS),
                                                   new Row("over-headroom",
                                                           "OVER_HEADROOM",
                                                           "book + b above min(H, H_ctl_override)",
                                                           GAPS + "; AD3"),
                                                   new Row("id-in-book",
                                                           "ID_IN_BOOK",
                                                           "a new seq for an id already in the book",
                                                           GAPS),
                                                   new Row("disk-low",
                                                           "DISK_LOW",
                                                           "disk_free below disk_floor",
                                                           DESIGN + " AD9, FI20; spelling C-WP11-REFUSAL"),
                                                   new Row("net-isolated-unsupported",
                                                           "NET_ISOLATED_UNSUPPORTED",
                                                           "an isolated offer before AD7 lands",
                                                           "gap-triage row 27; spelling C-WP11-REFUSAL"),
                                                   new Row("agent-failed",
                                                           "AGENT_FAILED",
                                                           "a step for the id failed on the agent (the id is named, the poll goes on)",
                                                           "C-POLL-ISOLATE; spelling is a marked guess"),
                                                   new Row("preflight-undecided",
                                                           "PREFLIGHT_UNDECIDED",
                                                           "a mutate unit refused before its control (definitions absent or outside the workspace)",
                                                           "design-v2-r2 MU2 :566-567; C-S6-DEFS"),
                                                   new Row("run-deadline-over-max",
                                                           "RUN_DEADLINE_OVER_MAX",
                                                           "an offer whose run deadline is above the agent's cap (D_max)",
                                                           "#258 C-V2-GC-LIMITS (c); spelling is a marked guess"));

    @Test
    void everyRowIsASpellingOfItsConstant() {
        assertSoftly(soft -> TABLE.forEach(row -> {
            var parsed = RefusalReason.refusalReason(row.text());

            soft.assertThat(parsed.isSuccess())
                .as("spelling %s (%s)",
                    row.text(),
                    row.source())
                .isTrue();
            parsed.onSuccess(reason -> {
                soft.assertThat(reason.name())
                    .as("constant of %s (%s)",
                        row.text(),
                        row.cause())
                    .isEqualTo(row.constant());
                soft.assertThat(reason.text())
                    .as("text of %s",
                        row.constant())
                    .isEqualTo(row.text());
            });
        }));
    }

    @Test
    void theTableNamesEveryRefusal_andNothingElseRefuses() {
        assertThat(List.of(RefusalReason.values()).stream().map(RefusalReason::text).toList()).containsExactlyElementsOf(TABLE.stream()
                                                                                                                              .map(Row::text)
                                                                                                                              .toList());
    }
}
