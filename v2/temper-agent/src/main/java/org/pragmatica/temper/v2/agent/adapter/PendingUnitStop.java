package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The unit stop `AgentMain` wires until S2 WP8: it FAILS naming what it waits for, never stops and never answers yes. WP8's stop
/// checks the unit's identity (the recorded name, `FragmentPath`, `InvocationID`) before it stops anything, so the agent never
/// stops a unit it did not start; a plain `systemctl stop temper-job-<id>` would trust the name alone, so none is wired here.
/// WP8 hand-off: replace `pendingUnitStop()` in `AgentMain.assemble` with its identity-checked `UnitStop`.
public record PendingUnitStop() implements UnitStop {
    public static UnitStop pendingUnitStop() {
        return new PendingUnitStop();
    }

    @Override
    public Result<Unit> stop(TicketId id) {
        return AgentError.Pending.pending("WP8 identity-checked stop of unit temper-job-" + id.value()).result();
    }
}
