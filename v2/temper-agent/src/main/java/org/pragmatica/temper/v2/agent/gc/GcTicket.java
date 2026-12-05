package org.pragmatica.temper.v2.agent.gc;

import java.time.Instant;

import org.pragmatica.lang.Option;


/// What the collector knows of one ticket: when the controller acknowledged its record (none: unknown, so nothing of it is
/// ever deleted), when its record was sealed, and the bundle it names.
public record GcTicket(String id, Option<Instant> acknowledgedAt, Option<Instant> sealedAt, Option<String> bundle) {
    public static GcTicket gcTicket(String id,
                                    Option<Instant> acknowledgedAt,
                                    Option<Instant> sealedAt,
                                    Option<String> bundle) {
        return new GcTicket(id, acknowledgedAt, sealedAt, bundle);
    }
}
