package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;


/// STUB: red-first.
public sealed interface SealedHashes {
    static Result<List<Sealed>> sealedHashes(TicketFiles files) {
        return UnitError.Unknown.unknown("stub").result();
    }

    record unused() implements SealedHashes {}
}
