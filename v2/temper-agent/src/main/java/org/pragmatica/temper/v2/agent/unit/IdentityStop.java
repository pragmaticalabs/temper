package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;


/// STUB (red commit): the real stop lands with the fix.
public record IdentityStop(CommandRunner runner, UnitIdentities identities) implements UnitStop {
    public IdentityStop(CommandRunner runner, UnitIdentities identities) {
        this.runner = runner;
        this.identities = identities;
        Components.nonNull(this);
    }

    public static IdentityStop identityStop(CommandRunner runner, UnitIdentities identities) {
        return new IdentityStop(runner, identities);
    }

    @Override
    public Result<Unit> stop(TicketId id) {
        return Result.success(unit());
    }
}
