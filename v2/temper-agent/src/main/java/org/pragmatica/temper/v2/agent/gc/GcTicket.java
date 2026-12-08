package org.pragmatica.temper.v2.agent.gc;

import java.time.Instant;

import org.pragmatica.lang.Option;


/// What the collector knows of one ticket (#258, C-V2-GC-LIMITS): either its acknowledgement finished (none of `AckHandler.DELETE_ORDER`'s files is left, or an orphan workspace or out directory) and since when, or it is
/// unsettled (some of them are still there: the ticket was accepted, started, sealed or stored and never acknowledged, `GcTickets`). An unsettled ticket carries the moment it was born (the mtime of its write-once `accept.json`,
/// the ticket directory's own where that is gone) and, when its sealed record has not been stored by the controller, the moment it was sealed: the record on this host is then the ONLY copy of the result.
public sealed interface GcTicket {
    String id();

    static GcTicket acknowledged(String id, Instant at) {
        return new Acknowledged(id, at);
    }

    static GcTicket unsettled(String id, Instant born, Option<Instant> unstoredSince) {
        return new Unsettled(id, born, unstoredSince);
    }

    record Acknowledged(String id, Instant at) implements GcTicket {}

    record Unsettled(String id, Instant born, Option<Instant> unstoredSince) implements GcTicket {}
}
