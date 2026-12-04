package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The refusals this process has made, listed under `refused[]` of every poll (MARKED GUESS G5: held in memory, one per id, the last
/// refusal of an id wins; a restart forgets them and the controller offers the id again).
public final class Refusals {
    private final Map<TicketId, Refused> byId = new ConcurrentHashMap<>();

    private Refusals() {}

    public static Refusals refusals() {
        return new Refusals();
    }

    public void record(Refused refused) {
        byId.put(refused.id(), refused);
    }

    public void forget(TicketId id) {
        byId.remove(id);
    }

    public void clear() {
        byId.clear();
    }

    public List<Refused> listed() {
        return byId.values()
                   .stream()
                   .toList();
    }
}
