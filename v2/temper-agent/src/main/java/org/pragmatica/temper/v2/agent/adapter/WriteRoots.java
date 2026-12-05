package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.temper.v2.agent.drift.Rootless;


/// The filesystems the agent and its jobs write to, besides the workspace (C-AD9-FS-A), the one place that names them: the agent state
/// dir (`~temper/.temper`), the rootless `temper-docker` data root and the job's temp dir. The job unit sets no `TMPDIR`
/// (`UnitArgv`), so its temp dir is `/tmp`. The disk guard reads each, deduplicated by `st_dev`.
public sealed interface WriteRoots {
    /// The job's temp dir: the job unit sets no `TMPDIR`, so it is `/tmp`.
    String JOB_TEMP = "/tmp";

    /// The roots for the agent whose state dir is `stateDir`.
    static List<String> roots(String stateDir) {
        return List.of(stateDir, Rootless.ROOT_DIR, JOB_TEMP);
    }

    record unused() implements WriteRoots {}
}
