package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.ByteCounts;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What the window reads of the queue's standing dependency, the user unit `temper-docker.service` (D849-851): the hierarchical
/// `oom_kill` of its cgroup (dockerd, containerd and every shim), and its `NRestarts` and `ActiveEnterTimestamp`, the two
/// properties a restart changes. A unit with no cgroup (not active) holds `oomKill = 0`.
///
/// The kills beside the unit (the job containers, C-R1-OOM-ATTRIB) are not here: the cgroup that holds the unit holds every job unit, so its counter is not a comparison counter (I-W2, `ComparisonCgroups`); the window
/// reads the unit's non-job neighbours one by one (`WindowSample.beside`).
public record DockerMark(long oomKill, long restarts, String activeEnter) {
    public DockerMark(long oomKill, long restarts, String activeEnter) {
        this.oomKill = oomKill;
        this.restarts = restarts;
        this.activeEnter = activeEnter;
        Components.nonNull(this);
        ByteCounts.check(DockerMark.class, oomKill, restarts, activeEnter).unwrap();
    }

    public static DockerMark dockerMark(long oomKill, long restarts, String activeEnter) {
        return new DockerMark(oomKill, restarts, activeEnter);
    }

    /// Row 1's evidence (D866): `NRestarts` or `ActiveEnterTimestamp` differs from the baseline's.
    public boolean restartedSince(DockerMark baseline) {
        return restarts != baseline.restarts || !activeEnter.equals(baseline.activeEnter);
    }

    /// The unit's kills since the baseline. A restarted unit's cgroup begins again at zero, so its `oom_kill` may be below the
    /// baseline's and everything it counts happened after it: the end value is the delta (MARKED GUESS, facts G-a, narrowed by
    /// C-V2-TIERS F1: the one place a counter may go backwards, because `NRestarts` or `ActiveEnterTimestamp` says the cgroup was
    /// created again). A unit that did not restart is held to `Counter`: a lower end is a failure.
    public Result<Long> oomKillSince(DockerMark baseline) {
        return restartedSince(baseline)
               ? Result.success(oomKill)
               : Counter.since(baseline.oomKill, oomKill);
    }
}
