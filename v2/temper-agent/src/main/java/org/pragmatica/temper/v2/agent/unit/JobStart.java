package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// IB1 step 4, second half, for one ticket of `running[]`: the unit is started once. `running[]` names the same ids on every poll, so
/// a ticket whose `unit.json` is there is already started and nothing runs (the start is idempotent); otherwise the unit starts with the
/// budget `b` and the spec of the ticket's `accept.json` (`UnitStarter`, which records the identity and proves the placement). A ticket
/// whose `accept.json` is absent or states no spec has nothing to start with and fails naming it.
public record JobStart(TicketStore tickets, UnitIdentities identities, UnitStarter starter) {
    public JobStart(TicketStore tickets, UnitIdentities identities, UnitStarter starter) {
        this.tickets = tickets;
        this.identities = identities;
        this.starter = starter;
        Components.nonNull(this);
    }

    public static JobStart jobStart(TicketStore tickets, UnitIdentities identities, UnitStarter starter) {
        return new JobStart(tickets, identities, starter);
    }

    public Result<Unit> start(TicketId id) {
        return identities.find(id)
                         .flatMap(found -> found.isPresent()
                                           ? success(unit())
                                           : launched(id));
    }

    private Result<Unit> launched(TicketId id) {
        return tickets.accept(id)
                      .flatMap(accept -> accept.map(this::specified)
                                               .or(() -> UnitError.NoSpec.noSpec(id.value()).result()));
    }

    private Result<Unit> specified(AcceptRecord accept) {
        return accept.spec()
                     .map(spec -> starter.start(accept.id(),
                                                accept.b(),
                                                spec)
                                         .mapToUnit())
                     .or(() -> UnitError.NoSpec.noSpec(accept.id().value()).result());
    }
}
