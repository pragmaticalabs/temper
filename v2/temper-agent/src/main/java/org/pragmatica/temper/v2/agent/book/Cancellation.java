package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// `cancels[]` of an answer (C-V234-R1 item 3): the agent records the cancel it received (`cancel.json`) BEFORE the revoke stops the unit, then
/// revokes. A revoke that stops the unit and then fails leaves the unit ended by that stop with the record in place, so the seal that follows
/// reads the cancel and says `cancelRequested`, not a lost signal. Only a ticket that runs (it has a `grant.json`) can be sealed, so only that
/// one is marked; the mark is created once, and a cancel stated again finds it there.
public record Cancellation(TicketStore tickets, TicketCreation creation, Revocation revocation) {
    public Cancellation(TicketStore tickets, TicketCreation creation, Revocation revocation) {
        this.tickets = tickets;
        this.creation = creation;
        this.revocation = revocation;
        Components.nonNull(this);
    }

    public static Cancellation cancellation(TicketStore tickets, TicketCreation creation, Revocation revocation) {
        return new Cancellation(tickets, creation, revocation);
    }

    public Result<Unit> cancel(TicketId id) {
        return Result.all(tickets.grant(id),
                          tickets.cancelRequested(id))
                     .flatMap((grant, marked) -> grant.isPresent() && !marked
                                                 ? creation.create(id, BookPaths.CANCEL, "{}")
                                                 : success(unit()))
                     .flatMap(done -> revocation.revoke(id));
    }
}
