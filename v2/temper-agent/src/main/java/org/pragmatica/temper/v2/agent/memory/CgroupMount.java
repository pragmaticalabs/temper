package org.pragmatica.temper.v2.agent.memory;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.seam.HostFiles;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The boot check of the cgroup2 mount (N1, C-F216-1): the agent reads `memory.events` as the hierarchical counters, and a cgroup2 mount
/// carrying `memory_localevents` makes that file count the cgroup alone. Not read yet: a stand-in that accepts every mount.
public sealed interface CgroupMount {
    static Result<Unit> checked(HostFiles files) {
        return success(unit());
    }

    record unused() implements CgroupMount {}
}
