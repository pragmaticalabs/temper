package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;


/// SEAM (job book WP3, self-update, window WP2): the statements of an answer that are not IB1's offers, `running[]` and
/// `revoked[]`: `cancels[]`, `acks[]`, `H_ctl_override`, `desired_agent`, `alarms`, and the IB2 reconciliation the answer
/// triggers.
public interface AnswerExtras {
    Result<Unit> apply(AnswerBody answer);
}
