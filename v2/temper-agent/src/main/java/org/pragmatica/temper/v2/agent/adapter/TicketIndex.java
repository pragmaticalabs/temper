package org.pragmatica.temper.v2.agent.adapter;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Option.some;


/// What the agent remembers between two reads of the ticket directories (#258, C-V2-TICKET-SCAN-2): the listing of `tickets/` that every read of a poll shares, and the tickets proven SETTLED, each remembered
/// with the modification time of its directory at the moment it was read. A ticket is settled only while its directory still has that time: any file created, removed or renamed in it, by this agent or by anything
/// else, moves the time, so the next listing finds it unsettled and every scan reads it again. A ticket just read is only a candidate (`settle`): the next listing, a poll later, promotes it when the directory's time is the same,
/// so two changes inside one coarse file-time tick cannot hide behind one reading.
/// In memory only: a restart reads every ticket once, and for a ticket stored and not yet acknowledged that includes one `accept.json` modification time (its birth, `born`): the rebuild after a restart reads N mtimes once, a startup
/// cost outside the quiet-poll invariant (C-V2-TICKET-SCAN-2). `born` is cached with the classification because `accept.json` is written once and never again (`DiskTicketCreation.create`, `DiskRecordWriter.writeOnce`: a second
/// write is refused), so its time cannot change while the ticket's directory has not; the collector (`GcTickets`) dates the ticket's collection by it and reads no ticket file in a quiet poll (#258 C-V2-GC-LIMITS).
/// The rest is in memory only too. The settled map is concurrent because the upload and collection workers read the agent's state beside the poll thread; a listing a worker reads
/// is stored only if no poll started a newer one meanwhile (`generation`).
final class TicketIndex {
    private record Listing(List<TicketId> ids, Map<TicketId, Option<Instant>> modified) {}

    private record Settled(Instant modified, Option<String> hash, Instant born) {}

    private final Map<TicketId, Settled> settled = new ConcurrentHashMap<>();
    private final Map<TicketId, Settled> candidates = new ConcurrentHashMap<>();
    private volatile Option<Listing> listing = none();
    private boolean armed;
    private long generation;

    private TicketIndex() {}

    static TicketIndex ticketIndex() {
        return new TicketIndex();
    }

    Option<List<TicketId>> cached() {
        return listing.map(Listing::ids);
    }

    /// A new poll: the listing is read again, and from now on it is shared (`offer`).
    synchronized long restart() {
        armed = true;
        listing = none();

        return++generation;
    }

    synchronized long generation() {
        return generation;
    }

    /// A listing read at `read`: stored when the index is shared and no newer one was begun; returned as it is either way.
    synchronized List<TicketId> offer(long read, List<TicketId> ids, List<Option<Instant>> times) {
        if (armed && read == generation) {
            listing = some(new Listing(ids, modifiedBy(ids, times)));
            settled.keySet().retainAll(Set.copyOf(ids));
            promoted();
        }

        return ids;
    }

    /// The candidates of the last poll whose directory has the time they were read at are settled; the others are dropped.
    private void promoted() {
        candidates.forEach((id, read) -> time(id).filter(read.modified()::equals)
                                             .onPresent(at -> settled.put(id, read)));
        candidates.clear();
    }

    /// A ticket directory this agent has just created: it is in the listing, with no time to trust until the next one.
    synchronized Unit created(TicketId id) {
        listing.filter(found -> !found.ids()
                                      .contains(id)).onPresent(found -> listing = some(with(found, id)));

        return Unit.unit();
    }

    private static Map<TicketId, Option<Instant>> modifiedBy(List<TicketId> ids, List<Option<Instant>> times) {
        return IntStream.range(0,
                               ids.size())
                        .boxed()
                        .collect(Collectors.toMap(ids::get, times::get));
    }

    private static Listing with(Listing found, TicketId id) {
        var modified = new HashMap<>(found.modified());

        modified.put(id, none());

        return new Listing(Stream.concat(found.ids().stream(),
                                         Stream.of(id))
                                 .sorted(Comparator.comparing(TicketId::value))
                                 .toList(),
                           modified);
    }

    boolean settled(TicketId id) {
        return option(settled.get(id)).map(known -> time(id).filter(known.modified()::equals)
                                                        .isPresent())
                     .or(false);
    }

    private Option<Instant> time(TicketId id) {
        return listing.flatMap(found -> option(found.modified().get(id)).flatMap(at -> at));
    }

    /// The sha-256 of a settled ticket's record; `none` for a cleaned one (it has no record) and for one not settled.
    Option<String> hash(TicketId id) {
        return settled(id)
               ? settled.get(id)
                        .hash()
               : none();
    }

    /// The moment a cleaned ticket was acknowledged (its directory's time); `none` for one stored and not yet acknowledged and for one not settled.
    Option<Instant> acknowledgedAt(TicketId id) {
        return settled(id) && settled.get(id)
                                     .hash()
                                     .isEmpty()
               ? time(id)
               : none();
    }

    /// The birth of a settled ticket that is stored and not yet acknowledged, as read when it was classified; `none` for a cleaned one and for one not settled.
    Option<Instant> born(TicketId id) {
        return settled(id) && settled.get(id)
                                     .hash()
                                     .isPresent()
               ? some(settled.get(id).born())
               : none();
    }

    /// `id` was read and nothing is left to do: a candidate at the time its directory has in this poll's listing, settled by the next listing that finds the same time. `born` is `accept.json`'s time, or the directory's where there is none.
    Unit settle(TicketId id, Option<String> hash, Option<Instant> born) {
        time(id).onPresent(at -> candidates.put(id, new Settled(at, hash, born.or(at))));

        return Unit.unit();
    }
}
