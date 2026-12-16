package org.pragmatica.temper.v2.protocol.record;

import java.util.List;

import org.pragmatica.temper.v2.protocol.check.Components;


/// The counter deltas a window value was computed from (AD5a, "the inputs"), carried beside it in the record: `vmstatOomKill`
/// is `V`, `rootChildren` the hierarchical `memory.events` of each root child X that holds no job unit (not `temper.slice`), `queueOomLocal` the `oom` of
/// `memory.events.local` of `temper.slice`, `ownOom` and `ownOomKill` those of the run's own subtree, `depOomKill` the
/// standing dependencies' `oom_kill`, `serviceOomKill` the `oom_kill` of the cgroups beside `temper-docker.service` in the cgroup that holds it (the
/// job containers, and every other unit there that holds no job unit; not the unit itself, not a job unit, not the holder's own counter, which holds the job units), `dockerRestarted` the `NRestarts` or `ActiveEnterTimestamp` change of
/// `temper-docker.service`, `journalGlobalKill` the journal's `Out of memory: Killed process` line. Information for the
/// reader; the verdict reads only the window value.
public record WindowDeltas(long vmstatOomKill,
                           List<RootChild> rootChildren,
                           long queueOomLocal,
                           long ownOom,
                           long ownOomKill,
                           long depOomKill,
                           long serviceOomKill,
                           boolean dockerRestarted,
                           boolean journalGlobalKill) {
    public WindowDeltas(long vmstatOomKill,
                        List<RootChild> rootChildren,
                        long queueOomLocal,
                        long ownOom,
                        long ownOomKill,
                        long depOomKill,
                        long serviceOomKill,
                        boolean dockerRestarted,
                        boolean journalGlobalKill) {
        rootChildren = List.copyOf(rootChildren);
        this.vmstatOomKill = vmstatOomKill;
        this.rootChildren = rootChildren;
        this.queueOomLocal = queueOomLocal;
        this.ownOom = ownOom;
        this.ownOomKill = ownOomKill;
        this.depOomKill = depOomKill;
        this.serviceOomKill = serviceOomKill;
        this.dockerRestarted = dockerRestarted;
        this.journalGlobalKill = journalGlobalKill;
        Components.nonNull(this);
    }

    public static WindowDeltas windowDeltas(long vmstatOomKill,
                                            List<RootChild> rootChildren,
                                            long queueOomLocal,
                                            long ownOom,
                                            long ownOomKill,
                                            long depOomKill,
                                            long serviceOomKill,
                                            boolean dockerRestarted,
                                            boolean journalGlobalKill) {
        return new WindowDeltas(vmstatOomKill,
                                rootChildren,
                                queueOomLocal,
                                ownOom,
                                ownOomKill,
                                depOomKill,
                                serviceOomKill,
                                dockerRestarted,
                                journalGlobalKill);
    }

    /// The window with every counter at zero.
    public static WindowDeltas quiet() {
        return windowDeltas(0, List.of(), 0, 0, 0, 0, 0, false, false);
    }

    /// One root child X (a top-level slice or `init.scope`): `Δk` and `Δo` of its hierarchical `memory.events`.
    public record RootChild(String name, long oomKill, long oom) {
        public RootChild(String name, long oomKill, long oom) {
            this.name = name;
            this.oomKill = oomKill;
            this.oom = oom;
            Components.nonNull(this);
        }

        public static RootChild rootChild(String name, long oomKill, long oom) {
            return new RootChild(name, oomKill, oom);
        }
    }
}
