package org.pragmatica.temper.v2.agent.adapter;

import java.time.Duration;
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
/// else, moves the time, so the next listing finds it unsettled and every scan reads it again. A time too recent to tell two changes apart is not trusted (`QUIET`): the ticket is settled by a later poll.
/// In memory only: a restart reads every ticket once. The settled map is concurrent because the upload and collection workers read the agent's state beside the poll thread; a listing a worker reads
/// is stored only if no poll started a newer one meanwhile (`generation`).
final class TicketIndex {
    /// [guess] A coarse file-time tick is at most 10 ms; ten of them is the margin. What would settle it: the host's timestamp granularity.
    static final Duration QUIET = Duration.ofMillis(100);

    private record Listing(List<TicketId> ids, Map<TicketId, Option<Instant>> modified) {}

    private record Settled(Instant modified, Option<String> hash) {}

    private final Map<TicketId, Settled> settled = new ConcurrentHashMap<>();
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
        }

        return ids;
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

    /// Settles `id` at the time its directory has in the listing, unless that time is too recent to trust.
    Unit settle(TicketId id, Option<String> hash, Instant now) {
        time(id).filter(at -> Duration.between(at, now).compareTo(QUIET) > 0)
            .onPresent(at -> settled.put(id,
                                         new Settled(at, hash)));

        return Unit.unit();
    }
}
