package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.mutate.MutateEnd.Finished;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The mutate driver (MU1): the control, then each mutant in order, one at a time.
public record MutateDriver(Edits edits, MutantBuild builds, RowSink rows) {
    public MutateDriver(Edits edits, MutantBuild builds, RowSink rows) {
        this.edits = edits;
        this.builds = builds;
        this.rows = rows;
        Components.nonNull(this);
    }

    public static MutateDriver mutateDriver(Edits edits, MutantBuild builds, RowSink rows) {
        return new MutateDriver(edits, builds, rows);
    }

    public Result<MutateEnd> run(MutateJob job) {
        return Result.success(Finished.finished(List.of()));
    }
}
