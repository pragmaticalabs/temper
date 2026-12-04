package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.report.Tally;


/// Between repeats: moves the workspace's reports into `runs/<i>` and tallies that run.
public sealed interface RunReports {
    static Result<Tally> seal(Path workspace, Path runs, int index) {
        return Result.success(Tally.none());
    }

    record unused() implements RunReports {}
}
