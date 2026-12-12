package org.pragmatica.temper.v2.protocol.wait;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// What a wait subject, or the wait, ended as; each constant is one row of §10.2's table (`FAILED` is every 10, `OK` every
/// success: PASSED, mutate complete, a merged PR, green checks). The code of each is in `ExitCodes`, the one table.
public enum WaitOutcome implements WireName {
    OK("ok"),
    FAILED("failed"),
    EMPTY("empty"),
    REFUSED("refused"),
    CANCELLED("cancelled"),
    LOST("lost"),
    INCOMPLETE("incomplete"),
    CONTROL_RED("control-red"),
    DEADLINE("deadline"),
    UNREACH("unreach"),
    ORPHANED("orphaned"),
    EJECTED("ejected"),
    HOST_SILENT("host-silent"),
    OVERDUE("overdue"),
    PROTOCOL("protocol"),
    USAGE("usage"),
    AUTH("auth");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown wait outcome: %s");
    private final String text;
    WaitOutcome(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    public static Result<WaitOutcome> waitOutcome(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
