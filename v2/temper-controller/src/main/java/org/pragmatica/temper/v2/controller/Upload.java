package org.pragmatica.temper.v2.controller;

/// IB4's two accepted answers to `PUT records/<id>`: `201` stored, or `200` the same hash already stored. Every other upload is
/// a `409`, a `ControllerError` (`NotLeaseHolder`, `RecordConflict`).
public sealed interface Upload {
    Ticket ticket();

    /// `201`: the lease holder's record, now `INGESTED`.
    record Stored(Ticket ticket) implements Upload {
        public static Stored stored(Ticket ticket) {
            return new Stored(ticket);
        }
    }

    /// `200`: a repeat of the stored hash; nothing changes.
    record Repeat(Ticket ticket) implements Upload {
        public static Repeat repeat(Ticket ticket) {
            return new Repeat(ticket);
        }
    }
}
