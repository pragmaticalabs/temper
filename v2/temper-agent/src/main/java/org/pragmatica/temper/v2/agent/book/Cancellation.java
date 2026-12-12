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
///
/// A job whose unit was started (`unit.json`) is STOPPED and kept (#329): its grant and accept stay, so the sweep seals the ended unit as cancelled (`stopped` with the
/// mark) or, when the job had already ended by itself, as what it was. Dropping it, as `revoked[]` does, left a ticket the controller still holds RUNNING that nothing
/// ever sealed: its directory stays, so `unknown[]` never named it. The controller states the cancel again while the ticket is RUNNING, and a stop of a unit already
/// stopped or released is a success, so the repeat is harmless. A job with no unit (accepted only, or granted and not yet started) has nothing to seal against and is revoked, as before.
public record Cancellation(TicketStore tickets,
                           TicketCreation creation,
                           Revocation revocation,
                           UnitIdentities identities) {
    public Cancellation(TicketStore tickets,
                        TicketCreation creation,
                        Revocation revocation,
                        UnitIdentities identities) {
        this.tickets = tickets;
        this.creation = creation;
        this.revocation = revocation;
        this.identities = identities;
        Components.nonNull(this);
    }

    public static Cancellation cancellation(TicketStore tickets,
                                            TicketCreation creation,
                                            Revocation revocation,
                                            UnitIdentities identities) {
        return new Cancellation(tickets, creation, revocation, identities);
    }

    public Result<Unit> cancel(TicketId id) {
        return Result.all(tickets.grant(id),
                          tickets.cancelRequested(id))
                     .flatMap((grant, marked) -> grant.isPresent() && !marked
                                                 ? creation.create(id, BookPaths.CANCEL, "{}")
                                                 : success(unit()))
                     .flatMap(done -> identities.find(id))
                     .flatMap(started -> started.isPresent()
                                         ? revocation.halt(id)
                                         : revocation.revoke(id));
    }
}
