package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;


/// Where a finished mutant's row is sealed (MU1: `rows/<mid>.json`, fsync and rename), one row per mutant, as it finishes.
public interface RowSink {
    Result<Unit> seal(MutantRow row);

    /// #497, #481: the control's own run (its testcases and failing tests), sealed after a green control before the first mutant and after a red one before the exit-16 end, so the record carries the baseline's counts (the reports are deleted once read, MU3). A sink that keeps none says nothing.
    default Result<Unit> control(OwnRun control) {
        return Result.success(Unit.unit());
    }
}
