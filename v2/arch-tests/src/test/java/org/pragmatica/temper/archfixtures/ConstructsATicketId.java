package org.pragmatica.temper.archfixtures;

import org.pragmatica.temper.v2.protocol.record.TicketId;

/// Failure input (C-V211-MINT): the public constructor called outside `TicketId`.
public final class ConstructsATicketId {
    public TicketId make() {
        return new TicketId("abcdefghijkl");
    }
}
