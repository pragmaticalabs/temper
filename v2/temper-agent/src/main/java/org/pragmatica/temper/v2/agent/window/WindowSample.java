package org.pragmatica.temper.v2.agent.window;

import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.ByteCounts;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas.RootChild;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// One read of AD5a's monotone inputs (D845-851): `/proc/vmstat oom_kill` (`V`), `k` and `o` of every root child's hierarchical
/// `memory.events`, `o` of `temper.slice`'s `memory.events.local`, and the docker unit's mark. The baseline is one, written into
/// `grant.json` at grant, so an agent restart loses nothing; the end is another, read at seal before the release. `at` is the
/// instant the sample was read: the kernel journal is read since the baseline's.
public record WindowSample(UtcInstant at,
                           long vmstat,
                           Map<String, EventCounts> roots,
                           long queueOomLocal,
                           DockerMark docker) {
    public WindowSample(UtcInstant at,
                        long vmstat,
                        Map<String, EventCounts> roots,
                        long queueOomLocal,
                        DockerMark docker) {
        roots = Map.copyOf(roots);
        this.at = at;
        this.vmstat = vmstat;
        this.roots = roots;
        this.queueOomLocal = queueOomLocal;
        this.docker = docker;
        Components.nonNull(this);
        ByteCounts.check(WindowSample.class, at, vmstat, roots, queueOomLocal, docker).unwrap();
    }

    public static WindowSample windowSample(UtcInstant at,
                                            long vmstat,
                                            Map<String, EventCounts> roots,
                                            long queueOomLocal,
                                            DockerMark docker) {
        return new WindowSample(at, vmstat, roots, queueOomLocal, docker);
    }

    /// The window's deltas, this sample being the end: `own` is the run's own subtree read at the end (a cgroup that did not
    /// exist at the baseline, so its counters are the delta), `journalGlobalKill` the journal's line. A counter below its
    /// baseline is a failure, never a delta (`Counter`); the docker unit's kills are the one exception (`DockerMark`).
    public Result<WindowDeltas> deltasSince(WindowSample baseline, EventCounts own, boolean journalGlobalKill) {
        return Result.all(Counter.since(baseline.vmstat, vmstat),
                          rootDeltas(baseline.roots),
                          Counter.since(baseline.queueOomLocal, queueOomLocal),
                          docker.oomKillSince(baseline.docker),
                          docker.serviceOomKillSince(baseline.docker))
                     .map((vmstatKills, rootChildren, queueKills, dockerKills, serviceKills) -> WindowDeltas.windowDeltas(vmstatKills,
                                                                                                                          rootChildren,
                                                                                                                          queueKills,
                                                                                                                          own.oom(),
                                                                                                                          own.oomKill(),
                                                                                                                          dockerKills,
                                                                                                                          serviceKills,
                                                                                                                          docker.restartedSince(baseline.docker),
                                                                                                                          journalGlobalKill));
    }

    /// One delta per root child read at the end; a baseline child with no end entry is dropped, and the drop loses no kill (F216-1).
    /// A descendant cgroup that is gone at the seal (a container, an iso child) is counted by its root child, because the
    /// root children are read from the hierarchical `memory.events`. A root child that is itself gone has no parent that is
    /// read; its kills are still in `vmstat`, which counts every kill, and no surviving root child holds them, so
    /// `WindowTable` row 2 (`V > sum k`) reads them as `host-oom`. What the drop cannot keep is that child's `oom`, so its
    /// kill reads as `host-oom` whether a limit or the host caused it. Carrying its baseline forward would add a delta of zero
    /// and no information, so it is not carried.
    private Result<List<RootChild>> rootDeltas(Map<String, EventCounts> before) {
        return Result.allOf(roots.entrySet()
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
