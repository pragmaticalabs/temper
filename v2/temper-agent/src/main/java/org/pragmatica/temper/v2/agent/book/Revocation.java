package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// IB1 step 4, `revoked[]`: the job leaves the book, never sealed. A ticket that runs (it has a `grant.json`) has its unit stopped
/// and its grant dropped first; then the `accept.json` goes, which is what a restarted agent reads as "not in the book". A step
/// that fails fails the revoke with the later files still there, so the next answer states the id again and every step is
/// idempotent (a unit that is not loaded, a file already gone). A ticket with an `accept.json` only has no unit to stop. Once the `accept.json` is gone the ticket's preparation of its workspace is forgotten (`forgotten`:
/// cancelled, its git cut, and its entry dropped, C-V241-R1 item 4); a cancel and a retirement go through here too.
public record Revocation(TicketStore tickets, UnitStop stop, TicketWrites writes, Fn1<Unit, TicketId> forgotten) {
    public Revocation(TicketStore tickets, UnitStop stop, TicketWrites writes, Fn1<Unit, TicketId> forgotten) {
        this.tickets = tickets;
        this.stop = stop;
        this.writes = writes;
        this.forgotten = forgotten;
        Components.nonNull(this);
    }

    public static Revocation revocation(TicketStore tickets,
                                        UnitStop stop,
                                        TicketWrites writes,
                                        Fn1<Unit, TicketId> forgotten) {
        return new Revocation(tickets, stop, writes, forgotten);
    }

    public Result<Unit> revoke(TicketId id) {
        return tickets.grant(id)
                      .flatMap(grant -> grant.isPresent()
                                        ? stopped(id)
                                        : success(unit()))
                      .flatMap(done -> writes.deleteAccept(id))
                      .map(done -> forgotten.apply(id));
    }

    /// The stop alone: the unit stops and the job stays in the book, grant and accept kept, so the seal that follows reads the ended unit (a cancel, #329).
    public Result<Unit> halt(TicketId id) {
        return stop.stop(id);
    }

    private Result<Unit> stopped(TicketId id) {
        return stop.stop(id)
                   .flatMap(done -> writes.deleteGrant(id));
    }
}
