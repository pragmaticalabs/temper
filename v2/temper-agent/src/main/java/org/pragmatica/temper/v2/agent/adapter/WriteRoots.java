package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;


/// The filesystems the agent and its jobs write to, besides the workspace (C-AD9-FS-A), the one place that names them: the agent state
/// dir (`~temper/.temper`) and the rootless `temper-docker` data root. A job's own temp dir lies under the state dir too (`<state>/jobs/<id>/tmp`, `UnitArgv.Layout.jobs`, #471), so the state dir's filesystem is the one it fills and no root of its
/// own is named for it (a separate root would be a path that does not exist until the first job: the guard reads an unreadable root as full). `/tmp` is no root any more: the unit's `TMPDIR` and `java.io.tmpdir` both point away from it.
/// MARKED GUESS: nothing of a job still writes `/tmp` (a tool that ignores both `TMPDIR` and the JVM property would). The disk guard reads each root, deduplicated by `st_dev`.
public sealed interface WriteRoots {
    /// The roots for the agent whose state dir is `stateDir`.
    static List<String> roots(String stateDir) {
        return List.of(stateDir, DockerRoot.PATH);
    }

    record unused() implements WriteRoots {}
}
