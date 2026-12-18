package org.pragmatica.temper.archfixtures;

import java.util.function.Function;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

/// Failure input (C-445-1): a read that derives the verdict again, from inside a lambda.
public final class RederivesTheVerdictInALambda {
    public Function<TicketRecord, Result<Verdict>> read() {
        return record -> VerdictRules.verdict(record);
    }
}
