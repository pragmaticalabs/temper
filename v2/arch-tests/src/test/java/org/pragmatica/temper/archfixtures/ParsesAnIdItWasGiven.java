package org.pragmatica.temper.archfixtures;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketId;

/// Control (C-V211-MINT): parsing an id that arrived (a path segment, a wire value) is not a mint.
public final class ParsesAnIdItWasGiven {
    public Result<TicketId> parse(String raw) {
        return TicketId.ticketId(raw);
    }
}
