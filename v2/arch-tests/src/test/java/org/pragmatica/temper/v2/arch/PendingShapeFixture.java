package org.pragmatica.temper.v2.arch;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.protocol.record.TicketId;

/// A control of `NoUnwiredSeamsArchTest`: a seam implementation under an ordinary name whose only method fails naming pending work. The
/// stand-in rule must flag it by its shape.
final class PendingShapeFixture implements UnitStop {
    @Override
    public Result<Unit> stop(TicketId id) {
        return AgentError.Pending.pending("a second stand-in").result();
    }
}
