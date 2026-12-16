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
    /// The one classification of a reason as spec-level or host-level (#407). The driver is who owns the cause: a spec-level reason belongs to the spec and every eligible
    /// host would give it, so a retry on any host fails the same way and the controller seals `REFUSED(reason)` instead of re-queueing; a host-level reason depends on the host's
    /// standing (headroom, book, disk, memory, capability, an agent step), so another host or a later poll may accept the same spec and the row returns to `WAITING`.
    /// `non-positive-budget` is host-level: an exclusive offer's budget is derived from the host's headroom. `budget-over-score-bound` is host-level at an offer: the bound is `0.75 * MemTotal` of the refusing host. `net-isolated-unsupported` is host-level: it is the agent's
    /// capability (builds run `--net host` until AD7), not the spec's fault. The submit-side reasons (VR4) are spec-level: they judge the spec text alone. `agent-failed` is host-level: the agent lists it in `refused[]` when a step for the id failed on that host (C-POLL-ISOLATE-A). `preflight-undecided` is not an admission reason: a mutate unit gives it as a seal verdict after it starts, never in `refused[]`, so `specLevel` is never asked of it (`false` here only keeps the switch total). If no active host supports `--net isolated` a ticket refused `net-isolated-unsupported` still loops: a known remaining case.
    public boolean specLevel() {
        return switch (this) {
            case RAW_SELECTOR, RAW_REPO_LOCAL, REPEATED_TEST_GOAL, WHITESPACE_ARGUMENT, UNKNOWN_ARGUMENT, NO_PHASE_OR_GOAL, NO_RUN_DEADLINE, RUN_DEADLINE_OVER_MAX -> true;
            case BUDGET_OVER_SCORE_BOUND, EXCLUSIVE_NEEDS_EMPTY_BOOK, NON_POSITIVE_BUDGET, OVER_HEADROOM, ID_IN_BOOK, DISK_LOW, NET_ISOLATED_UNSUPPORTED, AGENT_FAILED, PREFLIGHT_UNDECIDED -> false;
        };
    }
    public static Result<RefusalReason> refusalReason(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
