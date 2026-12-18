package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;


/// The filesystems the agent and its jobs write to, besides the workspace (C-AD9-FS-A), the one place that names them: the agent state
/// dir (`~temper/.temper`), the rootless `temper-docker` data root and `/tmp`. A job's own temp dir lies under the state dir (`<state>/jobs/<id>/tmp`, `UnitArgv.Layout.jobs`, #471), whose filesystem is the first root, so it needs no root of its
/// own (one that does not exist until the first job would read as full). `/tmp` stays: whatever ignores `TMPDIR` and `java.io.tmpdir` (non-JVM tools, a JVM a test starts with a cleaned environment) still writes there, and on a host where `/` and the
/// state dir are separate datasets only this root covers the root filesystem. It always exists. The disk guard reads each root, deduplicated by `st_dev`.
public sealed interface WriteRoots {
    /// The system temp dir, what a process that ignores the job's `TMPDIR` writes to.
    String TMP = "/tmp";

    /// The roots for the agent whose state dir is `stateDir`.
    static List<String> roots(String stateDir) {
        return List.of(stateDir, DockerRoot.PATH, TMP);
    }

    record unused() implements WriteRoots {}
}
