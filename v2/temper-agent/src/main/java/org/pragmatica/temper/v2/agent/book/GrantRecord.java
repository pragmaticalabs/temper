package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.temper.v2.agent.window.WindowSample;
import org.pragmatica.temper.v2.protocol.check.Components;


/// `grant.json` (IB1 step 4, first half): the epoch, the answer's `answer_seq`, the budget `b` the book sums (D761), and the window
/// baseline of AD5a, so an agent restart loses no kill evidence (D845-846). MARKED GUESS (G3): the layout; `GrantBudget` still
/// reads `b` from it.
public record GrantRecord(long epoch, long answerSeq, long b, WindowSample baseline) {
    public GrantRecord(long epoch, long answerSeq, long b, WindowSample baseline) {
        this.epoch = epoch;
        this.answerSeq = answerSeq;
        this.b = b;
        this.baseline = baseline;
        Components.nonNull(this);
    }

    public static GrantRecord grantRecord(long epoch, long answerSeq, long b, WindowSample baseline) {
        return new GrantRecord(epoch, answerSeq, b, baseline);
    }
}
