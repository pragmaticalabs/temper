package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.ByteCounts;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What the window reads of the queue's standing dependency, the user unit `temper-docker.service` (D849-851): the hierarchical
/// `oom_kill` of its cgroup (dockerd, containerd and every shim), and its `NRestarts` and `ActiveEnterTimestamp`, the two
/// properties a restart changes. A unit with no cgroup (not active) holds `oomKill = 0`.
///
/// `serviceOomKill` is the hierarchical `oom_kill` of the cgroup that holds the unit (C-R1-OOM-ATTRIB): with rootless docker on
/// the cgroupfs driver the job containers sit in `app.slice/<container id>`, beside the unit and not inside it, so the unit's own
/// cgroup never sees a container's kill. The cgroup that holds the unit counts the unit, the containers and every other unit in
/// it, so it is at least `oomKill`. Lapses when #256 (the systemd cgroup driver) puts the containers under a unit the window reads.
public record DockerMark(long oomKill, long serviceOomKill, long restarts, String activeEnter) {
    public DockerMark(long oomKill, long serviceOomKill, long restarts, String activeEnter) {
        this.oomKill = oomKill;
        this.serviceOomKill = serviceOomKill;
        this.restarts = restarts;
        this.activeEnter = activeEnter;
        Components.nonNull(this);
        ByteCounts.check(DockerMark.class, oomKill, serviceOomKill, restarts, activeEnter).unwrap();
    }

    public static DockerMark dockerMark(long oomKill, long serviceOomKill, long restarts, String activeEnter) {
        return new DockerMark(oomKill, serviceOomKill, restarts, activeEnter);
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

    /// The service's kills since the baseline, by the same rule as the unit's: a restart of the unit is the one place the cgroup
    /// that holds it may have begun again at zero (the user manager restarted with it), so its end value is the delta.
    public Result<Long> serviceOomKillSince(DockerMark baseline) {
        return restartedSince(baseline)
               ? Result.success(serviceOomKill)
               : Counter.since(baseline.serviceOomKill, serviceOomKill);
    }
}
