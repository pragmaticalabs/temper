package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;


/// Where a finished mutant's row is sealed (MU1: `rows/<mid>.json`, fsync and rename), one row per mutant, as it finishes.
public interface RowSink {
    Result<Unit> seal(MutantRow row);
}
