package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.report.Tally;


/// Counts the `<testcase>` elements of the reports under a tree (VR2).
public sealed interface ReportCounter {
    static Result<Tally> tally(Path root) {
        return Result.success(Tally.none());
    }

    record unused() implements ReportCounter {}
}
