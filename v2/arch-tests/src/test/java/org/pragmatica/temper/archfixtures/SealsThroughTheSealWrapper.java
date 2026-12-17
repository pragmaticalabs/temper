package org.pragmatica.temper.archfixtures;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.StoredSeal;

/// Failure input (C-445-1): a read that reaches the live tables through the seal's own wrapper.
public final class SealsThroughTheSealWrapper {
    public Result<StoredSeal> read(TicketRecord record) {
        return StoredSeal.sealingRecord(record);
    }
}
