package org.pragmatica.temper.v2.protocol.accept;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// The answer of `POST /api/v1/accepts` (MARKED GUESS G2): the row as it is stored, and how the post stands to it. `written`: this post
/// made the row (201). `exists`: a row of the same verdict was already stored (200). `conflict`: a row of another verdict was already
/// stored and stays (409), so the first verdict at a head is final. The row is always the stored one, never the post.
public record AcceptAnswer(Outcome outcome, Accept accept) {
    public enum Outcome implements WireName {
        WRITTEN("written"),
        EXISTS("exists"),
        CONFLICT("conflict");
        private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("An accept answer is written, exists or conflict, not: %s");
        private final String text;
        Outcome(String text) {
            this.text = text;
        }
        @Override
        public String text() {
            return text;
        }
        public static Result<Outcome> outcome(String text) {
            return WireName.parse(values(), text, UNKNOWN);
        }
    }

    public AcceptAnswer(Outcome outcome, Accept accept) {
        this.outcome = outcome;
        this.accept = accept;
        Components.nonNull(this);
    }

    public static AcceptAnswer acceptAnswer(Outcome outcome, Accept accept) {
        return new AcceptAnswer(outcome, accept);
    }
}
