package org.pragmatica.temper.archfixtures;

import java.security.SecureRandom;
import java.util.function.Supplier;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketId;

/// Failure input (C-V211-MINT): the draw and the build are in different methods of one class (the build is in a lambda).
public final class MintsFromASecureRandomInALambda {
    private final SecureRandom random = new SecureRandom();

    public Supplier<Result<TicketId>> mint() {
        return () -> TicketId.ticketId(Long.toString(random.nextLong(), 36));
    }
}
