package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.pragmatica.temper.v2.protocol.record.TicketId;


/// What the controller keeps of a host's latest poll for its own functions: `h` and `free` (AD3; the book is `h - free`, so an
/// empty book is `free == h`), the agent's `local_alarms[]` and the ids the answer to that poll revoked from `held[]`
/// (`revoked-held`). Both alarm lists are open while the latest poll keeps them (§9: computed on read).
public record Report(long h, long free, List<String> localAlarms, List<TicketId> revokedHeld) {
    public static Report report(long h, long free, List<String> localAlarms, List<TicketId> revokedHeld) {
        return new Report(h, free, List.copyOf(localAlarms), List.copyOf(revokedHeld));
    }

    public boolean bookEmpty() {
        return free == h;
    }
}
