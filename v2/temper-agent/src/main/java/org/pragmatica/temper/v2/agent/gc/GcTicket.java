package org.pragmatica.temper.v2.agent.gc;

import java.time.Instant;

import org.pragmatica.lang.Option;


/// What the collector knows of one ticket: when it was acknowledged (none: unknown, so nothing of it is ever deleted). A ticket is acknowledged once its record is stored (`UploadPaths.UPLOADED`)
/// or its ack cleanup has finished (`GcTickets`).
public record GcTicket(String id, Option<Instant> acknowledgedAt) {
    public static GcTicket gcTicket(String id, Option<Instant> acknowledgedAt) {
        return new GcTicket(id, acknowledgedAt);
    }
}
