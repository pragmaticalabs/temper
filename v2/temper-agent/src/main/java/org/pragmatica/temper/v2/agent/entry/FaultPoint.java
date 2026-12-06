package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.wire.WireName;


/// The places the S3A kill matrix stops the agent (design 5.1 IB1 steps 1-4; row `kill-matrix`). Each is a state IB1 says the
/// next answer states again, so a kill there must leave nothing to repair by a timer. Step 2 is the controller's compare-and-set;
/// its point is the agent's side of it: the controller has answered, the agent has not read the answer. Step 4 has two arms, a
/// start on `running[]` and a delete on `revoked[]`, and a point for each.
public enum FaultPoint implements WireName {
    ACCEPT_WRITTEN("ib1-step1-accept-written"),
    POLL_ANSWERED("ib1-step2-poll-answered"),
    ANSWER_READ("ib1-step3-answer-read"),
    GRANT_WRITTEN("ib1-step4-grant-written"),
    ACCEPT_DELETING("ib1-step4-revoked");
    private static final Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Unknown fault point: %s");
    private final String text;
    FaultPoint(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
    public static Result<FaultPoint> faultPoint(String text) {
        return WireName.parse(values(), text, UNKNOWN);
    }
}
