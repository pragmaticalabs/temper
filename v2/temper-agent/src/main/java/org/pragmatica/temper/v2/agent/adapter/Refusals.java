package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;


/// The refusals this process has made, listed under `refused[]` of every poll (MARKED GUESS G5: held in memory, one per id, the last
/// refusal of an id wins; a restart forgets them and the controller offers the id again).
public final class Refusals {
    private final Map<TicketId, Refused> byId = new ConcurrentHashMap<>();

    private Refusals() {}

    public static Refusals refusals() {
        return new Refusals();
    }

    public Unit record(Refused refused) {
        byId.put(refused.id(), refused);

        return unit();
    }

    /// An id that is accepted after it was refused leaves `refused[]`.
    public Unit forget(TicketId id) {
        byId.remove(id);

        return unit();
    }

    public List<Refused> listed() {
        return byId.values()
                   .stream()
                   .toList();
    }
}
