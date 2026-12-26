package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;


/// Where a finished mutant's row is sealed (MU1: `rows/<mid>.json`, fsync and rename), one row per mutant, as it finishes.
public interface RowSink {
    Result<Unit> seal(MutantRow row);

    /// #497, #481, #457: the control's own run (its testcases, its failing tests, whether it built, and the expected classes that ran no testcase), sealed after a green control before the first mutant and after a red one before the exit-16 end, so the record carries the baseline's counts (the reports are deleted once read, MU3). A sink that keeps none says nothing.
    default Result<Unit> control(OwnRun control, List<String> unran) {
        return Result.success(Unit.unit());
    }
}
