package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;


/// The ids the last answer stated as running that this agent has no ticket directory for, listed under `unknown[]` of every poll until an
/// answer states them no more (IB2 "no directory, no unit, in running[]": the controller seals `LOST(agent-unknown)`, and the id leaves
/// `running[]`). Held in memory, replaced whole by every answer, so it is exactly the last answer's difference; a restart forgets it and
/// the next answer states the ids again (the same discipline as `Refusals`).
public final class Unknowns {
    private final AtomicReference<List<TicketId>> ids = new AtomicReference<>(List.of());

    private Unknowns() {}

    public static Unknowns unknowns() {
        return new Unknowns();
    }

    /// The ids the last answer left without a directory: the whole list is replaced.
    public Unit replace(List<TicketId> lost) {
        ids.set(List.copyOf(lost));

        return unit();
    }

    public List<TicketId> listed() {
        return ids.get();
    }
}
