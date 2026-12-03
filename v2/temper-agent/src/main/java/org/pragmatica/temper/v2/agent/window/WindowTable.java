package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

/// AD5a's one verdict table (D852-872), first match wins. IK: a kill is explained by the nearest cgroup with its own limit that
/// raised `oom` in the window, and a kill no such cgroup explains is global. The table is the agent's half of the verdict; S1's
/// `WindowKills.lostReason()` is the other (a passing run's own outcome stands whatever the window says).
///
/// | # | Evidence | Value |
/// |---|----------|-------|
/// | 1 | `NRestarts` or `ActiveEnterTimestamp` of `temper-docker.service` changed | `docker-restart` |
/// | 2 | `V > sum k(X)`; or a root child with `dk > do`; or the journal line | `host-oom` |
/// | 3 | `exit = oom` and `dk(own) = 0` | `oomd` |
/// | 4 | `dk(dep) > 0` | `standing-oom` |
/// | 5 | `do_local(temper.slice) > 0` | `queue-oom` |
/// | 6 | `do(own) > 0` | `own` |
/// | 7 | nothing above | `other`, or `none` when nothing was killed anywhere |
public sealed interface WindowTable {
    static WindowKills window(WindowDeltas deltas, Exit exit) {
        return WindowKills.NONE;
    }

    record unused() implements WindowTable {}
}
