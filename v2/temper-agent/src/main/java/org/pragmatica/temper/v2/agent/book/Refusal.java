package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.temper.v2.protocol.spec.RefusalReason;


/// Why the agent refuses an offer (AD3); `text()` is the `reason` of `refused[{id, reason}]`. The spellings are S1's
/// `RefusalReason` table (C-S2-WP3-GAPS G-c): the agent holds no spelling of its own.
public enum Refusal {
    NO_RUN_DEADLINE(RefusalReason.NO_RUN_DEADLINE),
    EXCLUSIVE_NOT_ALONE(RefusalReason.EXCLUSIVE_NEEDS_EMPTY_BOOK),
    NON_POSITIVE_BUDGET(RefusalReason.NON_POSITIVE_BUDGET),
    OVER_SCORE_BOUND(RefusalReason.BUDGET_OVER_SCORE_BOUND),
    OVER_HEADROOM(RefusalReason.OVER_HEADROOM),
    ID_IN_BOOK(RefusalReason.ID_IN_BOOK),
    NET_ISOLATED_UNSUPPORTED(RefusalReason.NET_ISOLATED_UNSUPPORTED),
    DISK_LOW(RefusalReason.DISK_LOW);
    private final RefusalReason reason;
    Refusal(RefusalReason reason) {
        this.reason = reason;
    }
    public RefusalReason reason() {
        return reason;
    }
    public String text() {
        return reason.text();
    }
}
