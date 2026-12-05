package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.report.Tally;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;


/// Between repeats (VR2, VR5): moves the workspace's reports into `<runs>/<i>`, keeping each one's path below the workspace,
/// and tallies that run. Run `i`'s reports are never in run `i-1`'s directory, and the next run starts from a workspace with
/// no reports, so a run that writes none counts zero, not the run before. A run index sealed twice is refused: its directory
/// already holds a run.
public sealed interface RunReports {
    static Result<Tally> seal(Path workspace, Path runs, int index) {
        var run = runs.resolve(Integer.toString(index));

        return ReportCounter.reports(workspace)
                            .flatMap(reports -> moved(workspace, run, reports))
                            .flatMap(_ -> ReportCounter.tally(run));
    }

    private static Result<List<Path>> moved(Path workspace, Path run, List<Path> reports) {
        return Result.lift(thrown -> unreadable(run, thrown),
                           () -> Files.createDirectories(run.getParent()))
                     .flatMap(_ -> Result.lift(thrown -> unreadable(run, thrown),
                                               () -> Files.createDirectory(run)))
                     .flatMap(_ -> Result.allOf(reports.stream().map(report -> moveOne(workspace, run, report)).toList()));
    }

    private static Result<Path> moveOne(Path workspace, Path run, Path report) {
        var target = run.resolve(workspace.relativize(report));

        return Result.lift(thrown -> unreadable(report, thrown),
                           () -> Files.createDirectories(target.getParent()))
                     .flatMap(_ -> Result.lift(thrown -> unreadable(report, thrown),
                                               () -> Files.move(report, target)));
    }

    private static Cause unreadable(Path path, Throwable thrown) {
        return Unreadable.unreadable(path.toString(),
                                     thrown.getClass().getSimpleName() + ": " + thrown.getMessage());
    }

    record unused() implements RunReports {}
}
