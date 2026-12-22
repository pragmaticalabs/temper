package org.pragmatica.temper.v2.agent.gc;

import java.time.Instant;


/// A record in the agent's quarantine (`Quarantine`): the ticket it came from and the moment it was quarantined (the quarantine directory's own modification time, made at the move). It is no ticket of the book: it is
/// planned apart from the tickets ([GcPlan#quarantine], [GcPlan#refused]), so a ticket directory that still exists never hides it.
public record GcQuarantined(String id, Instant at) {
    public static GcQuarantined quarantined(String id, Instant at) {
        return new GcQuarantined(id, at);
    }
}
