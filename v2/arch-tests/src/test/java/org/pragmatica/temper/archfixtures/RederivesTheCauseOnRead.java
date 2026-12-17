package org.pragmatica.temper.archfixtures;

import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

/// Failure input (C-445-1): a read that derives the cause again beside a stored verdict.
public final class RederivesTheCauseOnRead {
    public TicketCause read(TicketRecord record, Verdict stored) {
        return CauseTable.cause(record, stored);
    }
}
