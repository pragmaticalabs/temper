package org.pragmatica.temper.v2.protocol.accept;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// The verdict of an accept row (design 9, `temper accept <pr> <sha> ACCEPT|REJECT`): the wire names are lower case, the spelling the
/// `accepts.verdict` CHECK of V006 holds (MARKED GUESS: the design fixes the verb's words, not the stored spelling).
public enum AcceptVerdict implements WireName {
    ACCEPT("accept"),
    REJECT("reject");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("An accept verdict is accept or reject, not: %s");
    private final String text;
    AcceptVerdict(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    public static Result<AcceptVerdict> acceptVerdict(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
