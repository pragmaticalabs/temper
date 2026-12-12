package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;


/// A run's closed window: the value the seven-row table gave, and the counter deltas it was computed from (both are fields of
/// the ticket record).
public record Window(WindowKills kills, WindowDeltas deltas, Option<String> unreadable) {
    public Window(WindowKills kills, WindowDeltas deltas, Option<String> unreadable) {
        this.kills = kills;
        this.deltas = deltas;
        this.unreadable = unreadable;
        Components.nonNull(this);
    }

    public static Window window(WindowKills kills, WindowDeltas deltas) {
        return new Window(kills, deltas, Option.none());
    }

    /// The window of a run whose own counters could not be read at the seal (#329: the cgroup of a failed job is gone): `unreadable`, with quiet deltas that claim nothing (the value says so) and the cause of the failed read, which the record carries (`TicketRecord.cause`).
    public static Window unreadable(Cause cause) {
        return new Window(WindowKills.UNREADABLE,
                          WindowDeltas.quiet(),
                          Option.some(cause.message()));
    }
}
