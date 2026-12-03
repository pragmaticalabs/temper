package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostTree;

import static org.pragmatica.lang.Result.success;


/// AD0's drift guard and `foreign-in-queue`.
public sealed interface Drift {
    static Result<DriftReading> read(HostFiles files, HostTree tree, CommandRunner runner, DriftTerms terms) {
        return success(DriftReading.driftReading(List.of(), List.of()));
    }

    record unused() implements Drift {}
}
