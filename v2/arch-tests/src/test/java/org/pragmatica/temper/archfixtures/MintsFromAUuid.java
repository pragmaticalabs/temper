package org.pragmatica.temper.archfixtures;

import java.util.UUID;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketId;

/// Failure input (C-V211-MINT): the way the daemon once minted a ticket id, a UUID text parsed as an id.
public final class MintsFromAUuid {
    public Result<TicketId> mint() {
        return TicketId.ticketId(UUID.randomUUID().toString());
    }
}
