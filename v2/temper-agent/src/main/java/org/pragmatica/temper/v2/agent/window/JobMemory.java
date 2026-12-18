package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What the job unit's cgroup held at its end (#470): `memory.peak`, and the `anon` of `memory.stat`, read from the copies the unit's `ExecStopPost` left (`UnitArgv.OWN_PEAK`, `UnitArgv.OWN_STAT`), because
/// systemd removes the cgroup with the unit. MEASURED NOTE: `memory.peak` counts page cache, so it is the cgroup's high-water charge and not the run's resident set; `anon` is only the anonymous part, at the end. Both are recorded.
///
/// Auto-sizing S1 adds the sizing signal: `pinnedMaxBytes` and `sampledSeconds` from the sampler's `own-pinned.max` (`PinnedSampler`), and `ownOomKills`, the `oom_kill` of the unit's own `memory.events` copy (`UnitArgv.OWN_EVENTS`).
///
/// A figure that cannot be read (no copy: the kernel has no `memory.peak`, the copy failed; or a copy that fits no grammar) is `none`, never 0 (C-S2-HOSTREAD). FER (degrade forward): the seal does not fail for it. What this earns: a record
/// for every ended job whatever the copies did, with the figure absent for a reader to see. The reading is through `HostText.captured` against the table entry's grammar, never by hand. Pinned by `JobMemoryReadTest`.
public record JobMemory(Option<Long> peakBytes,
                        Option<Long> anonEndBytes,
                        Option<Long> pinnedMaxBytes,
                        Option<Long> sampledSeconds,
                        Option<Long> ownOomKills) {
    public JobMemory(Option<Long> peakBytes,
                     Option<Long> anonEndBytes,
                     Option<Long> pinnedMaxBytes,
                     Option<Long> sampledSeconds,
                     Option<Long> ownOomKills) {
        this.peakBytes = peakBytes;
        this.anonEndBytes = anonEndBytes;
        this.pinnedMaxBytes = pinnedMaxBytes;
        this.sampledSeconds = sampledSeconds;
        this.ownOomKills = ownOomKills;
        Components.nonNull(this);
    }

    public static JobMemory jobMemory(Option<Long> peakBytes, Option<Long> anonEndBytes) {
        return jobMemory(peakBytes, anonEndBytes, Option.none(), Option.none(), Option.none());
    }

    public static JobMemory jobMemory(Option<Long> peakBytes,
                                      Option<Long> anonEndBytes,
                                      Option<Long> pinnedMaxBytes,
                                      Option<Long> sampledSeconds,
                                      Option<Long> ownOomKills) {
        return new JobMemory(peakBytes, anonEndBytes, pinnedMaxBytes, sampledSeconds, ownOomKills);
    }

    /// Nothing was read: a ticket whose unit never ran, or a seal that was not asked.
    public static JobMemory absent() {
        return jobMemory(Option.none(), Option.none());
    }

    /// The two figures of the copies at `peakCopy` and `statCopy`, the sampler's `own-pinned.max` at `pinnedCopy` (its max and the seconds it sampled) and the `oom_kill` of the unit's own `memory.events` copy at `eventsCopy`
    /// (the job cgroup is born at 0, so its end count is the delta of the run). Each figure that cannot be read is none, never 0, and does not take another with it.
    public static JobMemory read(HostFiles files,
                                 String peakCopy,
                                 String statCopy,
                                 String pinnedCopy,
                                 String eventsCopy) {
        return jobMemory(figure(HostText.findCaptured(files, HostPath.CGROUP_MEMORY_PEAK, peakCopy), HostTable::number),
                         figure(HostText.findCaptured(files, HostPath.CGROUP_MEMORY_STAT, statCopy), JobMemory::anon),
                         figure(HostText.findWritten(files, Grammar.OWN_PINNED_MAX, pinnedCopy), JobMemory::pinnedMax),
                         figure(HostText.findWritten(files, Grammar.OWN_PINNED_MAX, pinnedCopy),
                                JobMemory::sampledSeconds),
                         figure(HostText.findCaptured(files, HostPath.CGROUP_MEMORY_EVENTS, eventsCopy),
                                JobMemory::oomKill));
    }

    /// The two figures from the copies at the host paths `peakCopy` and `statCopy`.
    public static JobMemory read(HostFiles files, String peakCopy, String statCopy) {
        return jobMemory(figure(HostText.findCaptured(files, HostPath.CGROUP_MEMORY_PEAK, peakCopy), HostTable::number),
                         figure(HostText.findCaptured(files, HostPath.CGROUP_MEMORY_STAT, statCopy), JobMemory::anon));
    }

    private static Result<Long> anon(HostTable table) {
        return table.plain("anon");
    }

    private static Result<Long> pinnedMax(HostTable table) {
        return table.plain("max_bytes");
    }

    private static Result<Long> sampledSeconds(HostTable table) {
        return table.plain("sampled_seconds");
    }

    private static Result<Long> oomKill(HostTable table) {
        return table.plain("oom_kill");
    }

    private static Option<Long> figure(Result<Option<HostTable>> found, Fn1<Result<Long>, HostTable> pick) {
        return found.flatMap(read -> read.fold(() -> Result.success(Option.<Long> none()),
                                               table -> pick.apply(table)
                                                            .map(Option::some)))
                    .fold(_ -> Option.<Long> none(),
                          read -> read);
    }
}
