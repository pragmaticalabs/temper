package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// SEAM (WP8, gap-triage row 18): stops the job unit `temper-job-<id>`. WP8 supplies the implementation that checks the unit's
/// identity (the recorded name, `FragmentPath`, `InvocationID`) before `systemctl stop`, so the agent never stops a unit it did
/// not start; this interface is the stub WP12b is written against and carries no stop logic of its own. Idempotent: a unit
/// that is not loaded is a success.
public interface UnitStop {
    Result<Unit> stop(TicketId id);
}
