package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// The local alarm of a per-ticket step that failed (C-V234-R1 item 1, C-POLL-ISOLATE): the step (`accept`, `grant`, `start`, `revoke`, `cancel`,
/// `seal`), the ticket whose step failed and why, so an operator reads which job is stuck from the journal. `ticket` is `none` only when the
/// seal sweep could not list the tickets at all. The step's owner raises it and goes on; the next poll states the work again.
public record TicketAlarm(String step, Option<TicketId> ticket, Cause cause) {
    public TicketAlarm(String step, Option<TicketId> ticket, Cause cause) {
        this.step = step;
        this.ticket = ticket;
        this.cause = cause;
        Components.nonNull(this);
    }

    public static TicketAlarm ticketAlarm(String step, Option<TicketId> ticket, Cause cause) {
        return new TicketAlarm(step, ticket, cause);
    }

    /// The `step` of this ticket failed.
    public static TicketAlarm ofTicket(String step, TicketId id, Cause cause) {
        return ticketAlarm(step, some(id), cause);
    }

    /// The seal sweep could not read which tickets exist.
    public static TicketAlarm ofSweep(Cause cause) {
        return ticketAlarm("seal", none(), cause);
    }

    /// The journal line: the step, the ticket it names and the cause.
    public String line() {
        return step + "-failed " + ticket.map(TicketId::value)
                                         .or("(sweep)") + ": " + cause.message();
    }
}
