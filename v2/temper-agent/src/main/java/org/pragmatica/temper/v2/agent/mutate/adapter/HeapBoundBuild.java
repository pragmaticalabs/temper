package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.mutate.Bound;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild;
import org.pragmatica.temper.v2.agent.seam.MavenLog;
import org.pragmatica.temper.v2.protocol.check.Components;


/// C-T-MEMBOOK am2 (temper#577), used only for a unit booked below what the lane asked: a JVM takes its default heap from the booked limit, so a mutant whose build was not green while a JVM ran out of heap in it is not checked (`OOM`), never RED.
/// The JVM's own message is looked for in the part of the build log this build wrote. The mutant's id goes to `<out>/oom-jvm`, by which the ticket's cause is `oom-jvm` (`ReportFindings`) and the ticket is run once more at asked (`Rebooks`).
/// The control (no bound) is left as it is: a control out of heap already names that cause from the log.
public record HeapBoundBuild(MutantBuild builds, Path log) implements MutantBuild {
    public static final String MARKER = "oom-jvm";

    public HeapBoundBuild(MutantBuild builds, Path log) {
        this.builds = builds;
        this.log = log;
        Components.nonNull(this);
    }

    public static HeapBoundBuild heapBoundBuild(MutantBuild builds, Path log) {
        return new HeapBoundBuild(builds, log);
    }

    @Override
    public Result<BuildEnd> build(String mid, List<String> argv, Option<Bound> bound) {
        var from = written();

        return builds.build(mid, argv, bound)
                     .map(end -> bound.isPresent() && lacksGreen(end) && ranOutOfHeap(from)
                                 ? notChecked(mid, end)
                                 : end);
    }

    private static boolean lacksGreen(BuildEnd end) {
        return end.run()
                  .exitCode() != 0 || !end.run()
                                          .failures()
                                          .isEmpty();
    }

    /// The length of the log before the build. FER (degrade forward): one that cannot be read counts as 0, so an earlier build's message may leave a mutant unchecked, which costs the repeat at asked and never a false RED.
    private long written() {
        return HostAdapters.attributes(log,
                                       thrown -> HostAdapters.failure(thrown,
                                                                      log.toString()))
                           .map(BasicFileAttributes::size)
                           .or(0L);
    }

    private boolean ranOutOfHeap(long from) {
        return HostAdapters.anyLineFromNoFollow(log,
                                                from,
                                                MavenLog.OOME_LINE_LIMIT,
                                                MavenLog::jvmOome,
                                                Causes::fromThrowable).or(false);
    }

    /// FER (degrade forward): a marker that cannot be written leaves the row unchecked and the run INCOMPLETE, without the repeat.
    private BuildEnd notChecked(String mid, BuildEnd end) {
        return Result.lift(Causes::fromThrowable,
                           () -> Files.writeString(log.resolveSibling(MARKER),
                                                   mid + "\n",
                                                   StandardOpenOption.CREATE,
                                                   StandardOpenOption.APPEND))
                     .fold(_ -> outOfHeap(end),
                           _ -> outOfHeap(end));
    }

    private static BuildEnd outOfHeap(BuildEnd end) {
        return BuildEnd.buildEnd(end.run(), true, end.cpuUsec(), end.wallMillis());
    }
}
