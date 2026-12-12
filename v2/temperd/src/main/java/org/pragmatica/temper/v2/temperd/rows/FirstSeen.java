package org.pragmatica.temper.v2.temperd.rows;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.controller.ReadClock;


/// #329 first-seen, the read side: a `RUNNING` row stored before `since` existed has no `at` in its `state_detail`, so the backstop (`Ticket.lapsed`) has no bound to
/// count from. The controller's first read of such a row (a ticket read, a list, a cancel, a dedup, a log read) stores that read's time as its `at` in one statement, so the
/// bound is durable (a restart does not reset it) and does not wait for the row's host to poll: a host that never polls again is bounded too. The statement
/// touches only rows with no `at`, so a stamped row is never moved, and two concurrent reads store one time each at most once (the second finds `at` set).
/// The row is not sealed here: the stamp is the first sight, and the same read finds the row inside its bound.
public sealed interface FirstSeen {
    String STAMP = "UPDATE tickets SET state_detail = jsonb_set(state_detail, '{at}', to_jsonb(?::text))"
                 + " WHERE state = 'RUNNING' AND state_detail->>'at' IS NULL";

    static Promise<Unit> stamp(SqlConnector connector, ReadClock clock) {
        return connector.update(STAMP,
                                clock.now().text())
                        .map(_ -> Unit.unit());
    }

    /// The clock of the read, once the stamp is stored.
    static Promise<ReadClock> stamped(SqlConnector connector, ReadClock clock) {
        return stamp(connector, clock).map(_ -> clock);
    }

    record unused() implements FirstSeen {}
}
