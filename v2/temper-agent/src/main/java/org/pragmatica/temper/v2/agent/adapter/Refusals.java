package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;


/// The refusals this process has made, listed under `refused[]` of every poll (MARKED GUESS G5: held in memory, one per id, the last
/// refusal of an id wins; a restart forgets them and the controller offers the id again). Each refusal is also one journal line with its reason and the
/// count of every reason since the start, so a host that refuses for its reserve is told from one that is full.
public final class Refusals {
    private final Map<TicketId, Refused> byId = new ConcurrentHashMap<>();
    private final Map<String, Long> counts = new TreeMap<>();
    private final Consumer<String> journal;

    private Refusals(Consumer<String> journal) {
        this.journal = journal;
    }

    /// Refusals that are only listed.
    public static Refusals refusals() {
        return refusals(_ -> {});
    }

    public static Refusals refusals(Consumer<String> journal) {
        return new Refusals(journal);
    }

    public Unit record(Refused refused) {
        return record(refused, refused.reason());
    }

    /// `why` is what the count and the journal say; the controller is told the refusal's own reason.
    public Unit record(Refused refused, String why) {
        byId.put(refused.id(), refused);
        journal.accept("temper-agent refused " + refused.id().value() + ": " + why + "; since start " + counted(why));

        return unit();
    }

    private synchronized Map<String, Long> counted(String why) {
        counts.merge(why, 1L, Long::sum);

        return new TreeMap<>(counts);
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
