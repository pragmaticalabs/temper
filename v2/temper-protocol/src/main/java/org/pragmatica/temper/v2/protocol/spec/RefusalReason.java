package org.pragmatica.temper.v2.protocol.spec;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// Why a submit is refused (VR4); the reason of `exit = refused(reason)` and of `REFUSED(reason)`. Only `raw-selector` and
/// `budget-over-score-bound` are named in the design (VR4); the other spellings are marked guesses.
public enum RefusalReason implements WireName {
    RAW_SELECTOR("raw-selector"),
    RAW_REPO_LOCAL("raw-repo-local"),
    REPEATED_TEST_GOAL("repeated-test-goal"),
    WHITESPACE_ARGUMENT("whitespace-argument"),
    UNKNOWN_ARGUMENT("unknown-argument"),
    NO_PHASE_OR_GOAL("no-phase-or-goal"),
    BUDGET_OVER_SCORE_BOUND("budget-over-score-bound");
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
