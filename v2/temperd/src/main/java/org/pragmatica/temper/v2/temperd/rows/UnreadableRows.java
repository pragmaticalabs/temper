package org.pragmatica.temper.v2.temperd.rows;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Unit.unit;


/// The ids of the rows a read of this process could not decode and no later read that checks the record chain has decoded: the alarm `ticket-unreadable(<id>)` lists them.
/// MARKED GUESS (#556): kept in the process, not in the table, because a decode of every row on each read of the alarms costs too much; after a
/// restart an id is back at the first read that meets its row. An id whose row is gone is dropped at the next read of the alarms.
public final class UnreadableRows {
    private static final System.Logger LOG = System.getLogger(UnreadableRows.class.getName());
    private static final Set<String> IDS = ConcurrentHashMap.newKeySet();
    /// Rows that decode but cannot be served (a verdict that cannot be computed, a refusal that does not decode). Kept apart from
    /// `IDS`: a mapper that decodes such a row does not clear it, only serving it does.
    private static final Set<String> UNSERVED = ConcurrentHashMap.newKeySet();
    /// The offered rows whose `state_detail` does not decode, with the time of the first poll that met each: they have no readable offer time.
    private static final Map<String, UtcInstant> UNDATED_OFFERS = new ConcurrentHashMap<>();

    /// Of the ids in the one parameter (joined by commas, which no id holds), those that still have a row.
    private static final String STILL_STORED = "WITH ids AS (SELECT unnest(string_to_array(?, ',')) AS id)"
                                             + " SELECT id FROM ids WHERE EXISTS (SELECT 1 FROM tickets t WHERE t.id = ids.id)"
                                             + " OR EXISTS (SELECT 1 FROM refusals r WHERE r.id = ids.id) ORDER BY id";

    private UnreadableRows() {}

    /// Logged once per id, with the cause: the alarm carries none.
    static Unit met(UnreadableRow row, Cause cause) {
        if (IDS.add(row.id())) {
            LOG.log(System.Logger.Level.WARNING,
                    "ticket " + row.id() + " is unreadable: " + cause.message());
        }

        return unit();
    }

    static Unit read(String id) {
        IDS.remove(id);
        UNDATED_OFFERS.remove(id);

        return unit();
    }

    /// Logged once per id, as [#met].
    public static Unit unserved(String id, Cause cause) {
        if (UNSERVED.add(id)) {
            LOG.log(System.Logger.Level.WARNING, "ticket " + id + " cannot be served: " + cause.message());
        }

        return unit();
    }

    public static Unit served(String id) {
        UNSERVED.remove(id);

        return unit();
    }

    /// When a poll of this process first met `id` as an offer with no readable time: `now` at the first call, the same instant after it. The offer
    /// was made before that, so it has lapsed one offer lifetime later at the latest (counted anew after a restart).
    static UtcInstant undatedOfferSince(String id, UtcInstant now) {
        return UNDATED_OFFERS.computeIfAbsent(id, _ -> now);
    }

    /// The ids to raise an alarm for: every one met and not read since, whose row is still there.
    public static Promise<List<String>> open(SqlConnector connector) {
        var known = ids();

        return known.isEmpty()
               ? Promise.success(known)
               : connector.queryList(STILL_STORED,
                                     row -> row.getString("id"),
                                     String.join(",", known))
                          .map(stored -> dropped(known, stored));
    }

    private static List<String> dropped(List<String> known, List<String> stored) {
        known.stream().filter(id -> !stored.contains(id)).forEach(UnreadableRows::drop);

        return stored;
    }

    private static Unit drop(String id) {
        IDS.remove(id);
        UNSERVED.remove(id);
        UNDATED_OFFERS.remove(id);

        return unit();
    }

    private static List<String> ids() {
        return Stream.concat(IDS.stream(),
                             UNSERVED.stream())
                     .distinct()
                     .sorted()
                     .toList();
    }
}
