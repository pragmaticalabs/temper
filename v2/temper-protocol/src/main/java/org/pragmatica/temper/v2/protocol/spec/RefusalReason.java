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
    /// The one classification of a reason as spec-level or host-level (#407). The driver is who owns the cause: a spec-level reason is judged from the spec text alone and every agent
    /// of every version gives it, so a retry on any host fails the same way and the controller seals `REFUSED(reason)` at the first refusal (#352, #407) instead of re-queueing. Every
    /// other reason returns the row to `WAITING`: a host-level one depends on the host's standing (headroom, book, disk, capability, an agent step), so another host or a later poll may
    /// accept the same spec (`agent-failed` is host-level, and `preflight-undecided` is a seal verdict, not an admission
    /// reason); `run-deadline-over-max` and `net-isolated-unsupported` are bound to the agent build, so a newer agent may admit them and they follow [#versionBound] (C-352b), not this
    /// seal. Both switches name every constant and have no `default`, so a new constant does not compile until it is classified here and in
    /// [#versionBound]. A reason string the table does not know never reaches the switch (`refusalReason` fails to parse it), so it is never specLevel: re-queued, never lost.
    public boolean specLevel() {
        return switch (this) {
            case RAW_SELECTOR, RAW_REPO_LOCAL, REPEATED_TEST_GOAL, WHITESPACE_ARGUMENT, UNKNOWN_ARGUMENT, NO_PHASE_OR_GOAL, NO_RUN_DEADLINE -> true;
            case BUDGET_OVER_SCORE_BOUND, EXCLUSIVE_NEEDS_EMPTY_BOOK, NON_POSITIVE_BUDGET, OVER_HEADROOM, ID_IN_BOOK, DISK_LOW, AGENT_FAILED, PREFLIGHT_UNDECIDED, RUN_DEADLINE_OVER_MAX, NET_ISOLATED_UNSUPPORTED -> false;
        };
    }
    /// An offer refused for this reason is refused by every agent of the SAME version on every later poll, while a newer agent may admit it: `run-deadline-over-max`
    /// (`Admission.DEADLINE_MAX_SECONDS`, a compile-time constant of each agent build, Admission.java:29,86) and `net-isolated-unsupported` (the unconditional `--net host` check,
    /// Admission.java:76-77). The controller records the refusing host and its version; the ticket seals once every ACTIVE host has refused it at its current version (C-352b).
    public boolean versionBound() {
        return switch (this) {
            case RUN_DEADLINE_OVER_MAX, NET_ISOLATED_UNSUPPORTED -> true;
            case RAW_SELECTOR, RAW_REPO_LOCAL, REPEATED_TEST_GOAL, WHITESPACE_ARGUMENT, UNKNOWN_ARGUMENT, NO_PHASE_OR_GOAL, NO_RUN_DEADLINE, BUDGET_OVER_SCORE_BOUND, EXCLUSIVE_NEEDS_EMPTY_BOOK, NON_POSITIVE_BUDGET, OVER_HEADROOM, ID_IN_BOOK, DISK_LOW, AGENT_FAILED, PREFLIGHT_UNDECIDED -> false;
        };
    }
    public static Result<RefusalReason> refusalReason(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
