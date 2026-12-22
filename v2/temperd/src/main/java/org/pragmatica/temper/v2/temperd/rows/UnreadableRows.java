package org.pragmatica.temper.v2.temperd.rows;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;


/// The ids of the rows a read of this process could not decode and no later read has decoded: the alarm `ticket-unreadable(<id>)` lists them.
/// MARKED GUESS (#556): kept in the process, not in the table, because a decode of every row on each read of the alarms costs too much; after a
/// restart an id is back at the first read that meets its row.
public final class UnreadableRows {
    private static final System.Logger LOG = System.getLogger(UnreadableRows.class.getName());
    private static final Set<String> IDS = ConcurrentHashMap.newKeySet();
    /// Rows that decode but cannot be served (a verdict that cannot be computed, a refusal that does not decode). Kept apart from
    /// `IDS`: a mapper that decodes such a row does not clear it, only serving it does.
    private static final Set<String> UNSERVED = ConcurrentHashMap.newKeySet();

    private UnreadableRows() {}

    /// Logged once per id, with the cause: the alarm carries none.
    static void met(UnreadableRow row, Cause cause) {
        if (IDS.add(row.id())) {
            LOG.log(System.Logger.Level.WARNING,
                    "ticket " + row.id() + " is unreadable: " + cause.message());
        }
    }

    static void read(String id) {
        IDS.remove(id);
    }

    /// Logged once per id, as [#met].
    public static void unserved(String id, Cause cause) {
        if (UNSERVED.add(id)) {
            LOG.log(System.Logger.Level.WARNING, "ticket " + id + " cannot be served: " + cause.message());
        }
    }

    public static void served(String id) {
        UNSERVED.remove(id);
    }

    public static List<String> ids() {
        return Stream.concat(IDS.stream(),
                             UNSERVED.stream())
                     .distinct()
                     .sorted()
                     .toList();
    }
}
