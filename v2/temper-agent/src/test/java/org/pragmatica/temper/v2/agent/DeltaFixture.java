package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.List;

import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas.RootChild;

/// One fake counter set of AD5a's inputs, as the deltas the table reads. Starts quiet; each call sets one input.
final class DeltaFixture {
    private long vmstat;
    private final List<RootChild> roots = new ArrayList<>();
    private long queueOomLocal;
    private long ownOom;
    private long ownOomKill;
    private long depOomKill;
    private long serviceOomKill;
    private boolean dockerRestarted;
    private boolean journalGlobalKill;

    static DeltaFixture quiet() {
        return new DeltaFixture();
    }

    DeltaFixture vmstat(long kills) {
        vmstat = kills;
        return this;
    }

    DeltaFixture root(String name, long kills, long oomEvents) {
        roots.add(RootChild.rootChild(name, kills, oomEvents));
        return this;
    }

    DeltaFixture queueLocal(long oomEvents) {
        queueOomLocal = oomEvents;
        return this;
    }

    DeltaFixture own(long oomEvents, long kills) {
        ownOom = oomEvents;
        ownOomKill = kills;
        return this;
    }

    DeltaFixture dep(long kills) {
        depOomKill = kills;
        return this;
    }

    /// Kills in cgroups beside the docker unit that hold no job unit (the job containers).
    DeltaFixture beside(long kills) {
        serviceOomKill = kills;
        return this;
    }

    DeltaFixture dockerRestart() {
        dockerRestarted = true;
        return this;
    }

    DeltaFixture journalLine() {
        journalGlobalKill = true;
        return this;
    }

    WindowDeltas deltas() {
        return WindowDeltas.windowDeltas(vmstat, roots, queueOomLocal, ownOom, ownOomKill, depOomKill, serviceOomKill, dockerRestarted, journalGlobalKill);
    }
}
