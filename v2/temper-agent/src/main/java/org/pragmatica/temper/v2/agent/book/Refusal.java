package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.temper.v2.protocol.spec.RefusalReason;


/// Why the agent refuses an offer (AD3); `text()` is the `reason` of `refused[{id, reason}]`. Only `budget-over-score-bound`
/// is a name the design fixes (VR4); the other spellings are marked guesses (G-c).
public enum Refusal {
    NO_RUN_DEADLINE("no-run-deadline"),
    EXCLUSIVE_NOT_ALONE("exclusive-needs-empty-book"),
    NON_POSITIVE_BUDGET("non-positive-budget"),
    OVER_SCORE_BOUND(RefusalReason.BUDGET_OVER_SCORE_BOUND.text()),
    OVER_HEADROOM("over-headroom");
    private final String text;
    Refusal(String text) {
        this.text = text;
    }
    public String text() {
        return text;
    }
}
