package org.pragmatica.temper.v2.protocol.spec;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// Why a submit is refused (VR4) or an offer is refused (AD3); the reason of `exit = refused(reason)`, of `REFUSED(reason)` and of
/// `refused[{id, reason}]`. Only `raw-selector` and `budget-over-score-bound` are named in the design (VR4); the other spellings
/// are marked guesses (`agent-failed`, C-POLL-ISOLATE: the agent could not carry out a step for this id; MARKED GUESS: the spelling) and the nine of a source the agent cannot prepare (`bundle-too-large` to `workspace-not-made`, C-SSTART-RATCHET A4; MARKED GUESS: the spellings, they are `SourceError.reason()`'s). The agent's five (`no-run-deadline` to `id-in-book`) were adopted in C-S2-WP3-GAPS (G-c): this table is
/// their one source.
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
    BUNDLE_TOO_LARGE("bundle-too-large"),
    BUNDLE_HASH_MISMATCH("bundle-hash-mismatch"),
    BUNDLE_NOT_FETCHED("bundle-not-fetched"),
    BUNDLE_UNVERIFIABLE("bundle-unverifiable"),
    BASE_MISSING("base-missing"),
    HEAD_INVALID("head-invalid"),
    HEAD_MISMATCH("head-mismatch"),
    WORKSPACE_WRONG("workspace-wrong"),
    WORKSPACE_NOT_MADE("workspace-not-made");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown refusal reason: %s");
    private final String text;
    RefusalReason(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    /// Whether the refusal is one the agent could not avoid, so the ticket is not at fault (C-POLL-ISOLATE-A): `agent-failed` and the nine of a source that
    /// cannot be prepared (C-SSTART-RATCHET A4, MARKED GUESS: the spellings are `SourceError.reason()`'s). The controller returns such a row to `WAITING`,
    /// offers it again and never seals it `REFUSED`.
    public boolean agentSide() {
        return ordinal() >= AGENT_FAILED.ordinal();
    }
    public static Result<RefusalReason> refusalReason(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
