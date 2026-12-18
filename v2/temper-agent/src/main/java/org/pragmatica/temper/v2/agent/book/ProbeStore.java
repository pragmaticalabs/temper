package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The ticket's docker probe outcome (#414): written once at the ticket's start, read by the seal. Absent for a ticket whose start predates the probe.
public interface ProbeStore {
    /// The outcome recorded for the ticket, or `none` when its `docker-probe` is proven absent.
    Result<Option<ProbeOutcome>> find(TicketId id);
    /// Records the outcome, once: a ticket that already has one is refused and its first outcome stays as it was.
    Result<Unit> record(TicketId id, ProbeOutcome outcome);
}
