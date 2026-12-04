package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;


/// A run's closed window: the value the seven-row table gave, and the counter deltas it was computed from (both are fields of
/// the ticket record).
public record Window(WindowKills kills, WindowDeltas deltas) {
    public Window(WindowKills kills, WindowDeltas deltas) {
        this.kills = kills;
        this.deltas = deltas;
        Components.nonNull(this);
    }

    public static Window window(WindowKills kills, WindowDeltas deltas) {
        return new Window(kills, deltas);
    }
}
