package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.temper.v2.protocol.check.Components;

/// What the window reads of the queue's standing dependency, the user unit `temper-docker.service` (D849-851): the hierarchical
/// `oom_kill` of its cgroup (dockerd, containerd and every shim), and its `NRestarts` and `ActiveEnterTimestamp`, the two
/// properties a restart changes. A unit with no cgroup (not active) holds `oomKill = 0`.
public record DockerMark(long oomKill, long restarts, String activeEnter) {
    public DockerMark(long oomKill, long restarts, String activeEnter) {
        this.oomKill = oomKill;
        this.restarts = restarts;
        this.activeEnter = activeEnter;
        Components.nonNull(this);
    }

    public static DockerMark dockerMark(long oomKill, long restarts, String activeEnter) {
        return new DockerMark(oomKill, restarts, activeEnter);
    }

    /// Row 1's evidence (D866): `NRestarts` or `ActiveEnterTimestamp` differs from the baseline's.
    public boolean restartedSince(DockerMark baseline) {
        return restarts != baseline.restarts || ! activeEnter.equals(baseline.activeEnter);
    }
}
