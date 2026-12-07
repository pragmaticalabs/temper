package org.pragmatica.temper.v2.protocol.spec;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// Why a submit is refused (VR4) or an offer is refused (AD3); the reason of `exit = refused(reason)`, of `REFUSED(reason)` and of
/// `refused[{id, reason}]`. Only `raw-selector` and `budget-over-score-bound` are named in the design (VR4); the other spellings
/// are marked guesses (`preflight-undecided` is MU2's own text, design-v2-r2.md:566-567: a mutate unit refused before its control; `agent-failed`, C-POLL-ISOLATE: the agent could not carry out a step for this id; MARKED GUESS: the spelling). The agent's five (`no-run-deadline` to `id-in-book`) were adopted in C-S2-WP3-GAPS (G-c): this table is
/// their one source. `run-deadline-over-max` (#258, C-V2-GC-LIMITS (c)): an offer whose run deadline exceeds the agent's `Admission.DEADLINE_MAX_SECONDS`; MARKED GUESS: the spelling.
public enum RefusalReason implements WireName {
    RAW_SELECTOR("raw-selector"),
    RAW_REPO_LOCAL("raw-repo-local"),
    REPEATED_TEST_GOAL("repeated-test-goal"),
    WHITESPACE_ARGUMENT("whitespace-argument"),
    UNKNOWN_ARGUMENT("unknown-argument"),
    NO_PHASE_OR_GOAL("no-phase-or-goal"),
    BUDGET_OVER_SCORE_BOUND("budget-over-score-bound"),
    NO_RUN_DEADLINE("no-run-deadline"),
    EXCLUSIVE_NEEDS_EMPTY_BOOK("exclusive-needs-empty-book"),
    NON_POSITIVE_BUDGET("non-positive-budget"),
    OVER_HEADROOM("over-headroom"),
    ID_IN_BOOK("id-in-book"),
    DISK_LOW("disk-low"),
    NET_ISOLATED_UNSUPPORTED("net-isolated-unsupported"),
    AGENT_FAILED("agent-failed"),
    PREFLIGHT_UNDECIDED("preflight-undecided"),
    RUN_DEADLINE_OVER_MAX("run-deadline-over-max");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown refusal reason: %s");
    private final String text;
    RefusalReason(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    public static Result<RefusalReason> refusalReason(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
