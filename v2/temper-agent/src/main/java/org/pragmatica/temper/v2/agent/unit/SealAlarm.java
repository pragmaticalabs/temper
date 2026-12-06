package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// The local alarm of a seal that failed (C-V234-R1 item 1): the ticket whose seal failed and why, so an operator reads which job is stuck
/// from the journal. `ticket` is `none` only when the sweep could not list the tickets at all. The sweep raises it and goes on; the next poll
/// reads every started ticket again.
public record SealAlarm(Option<TicketId> ticket, Cause cause) {
    public SealAlarm(Option<TicketId> ticket, Cause cause) {
        this.ticket = ticket;
        this.cause = cause;
        Components.nonNull(this);
    }

    public static SealAlarm sealAlarm(Option<TicketId> ticket, Cause cause) {
        return new SealAlarm(ticket, cause);
    }

    /// The seal of this ticket failed.
    public static SealAlarm ofTicket(TicketId id, Cause cause) {
        return sealAlarm(some(id), cause);
    }

    /// The sweep could not read which tickets exist.
    public static SealAlarm ofSweep(Cause cause) {
        return sealAlarm(none(), cause);
    }

    /// The journal line: the alarm's name, the ticket it names and the cause.
    public String line() {
        return "seal-failed " + ticket.map(TicketId::value)
                                      .or("(sweep)") + ": " + cause.message();
    }
}
