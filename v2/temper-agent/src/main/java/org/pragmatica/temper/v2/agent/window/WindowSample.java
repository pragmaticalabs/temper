package org.pragmatica.temper.v2.agent.window;

import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.ByteCounts;
import org.pragmatica.temper.v2.agent.window.ComparisonCgroups.Picked;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas.RootChild;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// One read of AD5a's monotone inputs (D845-851): `/proc/vmstat oom_kill` (`V`), `k` and `o` of every root child's hierarchical
/// `memory.events` (the root children that hold no job unit: `ComparisonCgroups`), `o` of `temper.slice`'s `memory.events.local`, the docker unit's mark, and `beside`, the `memory.events` of each cgroup beside the
/// docker unit in its holder that holds no job unit (the job containers). The baseline is one, written into
/// `grant.json` at grant, so an agent restart loses nothing; the end is another, read at seal before the release. `at` is the
/// instant the sample was read: the kernel journal is read since the baseline's. The two comparison maps are `ComparisonCgroups.Picked`, a type only the picker constructs, so a sample whose roots or beside skipped the picker does not compile.
public record WindowSample(UtcInstant at,
                           long vmstat,
                           Picked roots,
                           long queueOomLocal,
                           DockerMark docker,
                           Picked beside) {
    public WindowSample(UtcInstant at,
                        long vmstat,
                        Picked roots,
                        long queueOomLocal,
                        DockerMark docker,
                        Picked beside) {
        this.at = at;
        this.vmstat = vmstat;
        this.roots = roots;
        this.queueOomLocal = queueOomLocal;
        this.docker = docker;
        this.beside = beside;
        Components.nonNull(this);
        ByteCounts.check(WindowSample.class, at, vmstat, roots, queueOomLocal, docker, beside).unwrap();
    }

    public static WindowSample windowSample(UtcInstant at,
                                            long vmstat,
                                            Picked roots,
                                            long queueOomLocal,
                                            DockerMark docker,
                                            Picked beside) {
        return new WindowSample(at, vmstat, roots, queueOomLocal, docker, beside);
    }

    /// The window's deltas, this sample being the end: `own` is the run's own subtree read at the end (a cgroup that did not
    /// exist at the baseline, so its counters are the delta), `journalGlobalKill` the journal's line. A counter below its
    /// baseline is a failure, never a delta (`Counter`); the docker unit's kills are the one exception (`DockerMark`).
    public Result<WindowDeltas> deltasSince(WindowSample baseline, EventCounts own, boolean journalGlobalKill) {
        return Result.all(Counter.since(baseline.vmstat, vmstat),
                          rootDeltas(baseline.roots.counters()),
                          Counter.since(baseline.queueOomLocal, queueOomLocal),
                          docker.oomKillSince(baseline.docker))
                     .map((vmstatKills, rootChildren, queueKills, dockerKills) -> WindowDeltas.windowDeltas(vmstatKills,
                                                                                                            rootChildren,
                                                                                                            queueKills,
                                                                                                            own.oom(),
                                                                                                            own.oomKill(),
                                                                                                            dockerKills,
                                                                                                            besideKills(baseline),
                                                                                                            docker.restartedSince(baseline.docker),
                                                                                                            journalGlobalKill));
    }

    /// The kills beside the docker unit since the baseline: each cgroup read at the end counts its delta, a cgroup with no baseline entry (a container that began in the window) counts all it holds, and one that was in the
    /// baseline and is gone is dropped, as a root child is. A cgroup whose end is below its baseline was made again under its name (a unit that restarted, for it is the one kind that keeps its name): everything it holds
    /// happened after, so its end is its delta (MARKED GUESS, the rule `DockerMark.oomKillSince` has for the docker unit).
    private long besideKills(WindowSample baseline) {
        return beside.counters()
                     .entrySet()
                     .stream()
                     .mapToLong(entry -> besideDelta(entry.getValue().oomKill(),
                                                     baseline.beside.counters()
                                                                    .getOrDefault(entry.getKey(),
                                                                                  EventCounts.eventCounts(0, 0))
                                                                    .oomKill()))
                     .sum();
    }

    private static long besideDelta(long end, long base) {
        return end >= base
               ? end - base
               : end;
    }

    /// One delta per root child read at the end; a baseline child with no end entry is dropped, and the drop loses no kill (F216-1).
    /// A descendant cgroup that is gone at the seal (a container, an iso child) is counted by its root child, because the
    /// root children are read from the hierarchical `memory.events`. A root child that is itself gone has no parent that is
    /// read; its kills are still in `vmstat`, which counts every kill, and no surviving root child holds them, so
    /// `WindowTable` row 2 (`V > sum k`) reads them as `host-oom`. What the drop cannot keep is that child's `oom`, so its
    /// kill reads as `host-oom` whether a limit or the host caused it. Carrying its baseline forward would add a delta of zero
    /// and no information, so it is not carried.
    private Result<List<RootChild>> rootDeltas(Map<String, EventCounts> before) {
        return Result.allOf(roots.counters()
                                 .entrySet()
                                 .stream()
                                 .sorted(Entry.comparingByKey())
                                 .map(entry -> rootDelta(entry, before))
                                 .toList());
    }

    private static Result<RootChild> rootDelta(Entry<String, EventCounts> end, Map<String, EventCounts> before) {
        var base = before.getOrDefault(end.getKey(), EventCounts.eventCounts(0, 0));

        return Result.all(Counter.since(base.oomKill(),
                                        end.getValue().oomKill()),
                          Counter.since(base.oom(),
                                        end.getValue().oom()))
                     .map((oomKill, oom) -> RootChild.rootChild(end.getKey(),
                                                                oomKill,
                                                                oom));
    }
}
