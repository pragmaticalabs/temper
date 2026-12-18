package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// SEAM (seal, S2 WP8): what the seal calls once the run's exit is known and before it releases the unit (AD5a: the end is read at
/// seal before the release, because `own(r)` vanishes with the release). The window comes back for the ticket record, or the
/// read fails and the seal alarms; a window is never invented. `isolated` says whether the job ran in its own `temper-iso-<id>.slice`
/// (MARKED GUESS G1: the seal knows it). The seal is ordered after the unit's snapshot of its own counters (I-W1, `OwnSnapshot`) by the unit's end state (`UnitSettle`), not by time: the caller settles the unit first.
public interface SealWindow {
    Result<Window> atSeal(TicketId id, boolean isolated, Exit exit);

    /// What the job unit's cgroup held at its end (#470), from the copies the unit left; a figure not read is absent, never 0. A window that has no such copies reads nothing.
    default JobMemory memoryAtSeal(TicketId id) {
        return JobMemory.absent();
    }
}
