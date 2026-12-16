package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// SEAM (seal, S2 WP8): what the seal calls once the run's exit is known and before it releases the unit (AD5a: the end is read at
/// seal before the release, because `own(r)` vanishes with the release). The window comes back for the ticket record, or the
/// read fails and the seal alarms; a window is never invented. `isolated` says whether the job ran in its own `temper-iso-<id>.slice`
/// (MARKED GUESS G1: the seal knows it). `endedAt` is the unit's main exit (none when it has none): the seal is ordered after the unit's snapshot of its own counters (I-W1, `OwnSnapshot`), so a snapshot that is not
/// there yet fails with `OwnSnapshot.Pending` until its bound, counted from `endedAt`, has passed.
public interface SealWindow {
    Result<Window> atSeal(TicketId id, boolean isolated, Exit exit, Option<UtcInstant> endedAt);
}
