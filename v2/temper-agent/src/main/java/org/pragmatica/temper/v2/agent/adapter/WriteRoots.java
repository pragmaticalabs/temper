package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;


/// The filesystems the agent and its jobs write to, besides the workspace (C-AD9-FS-A), the one place that names them: the agent state
/// dir (`~temper/.temper`) and the rootless `temper-docker` data root. The job's temp dir and home lie under its workspace (`UnitArgv.jobEnvironment`, #471), which the guard measures as
/// `GuardTerms.workspace`, so the job writes where the guard measures; nothing of a job writes to `/tmp` any more. The disk guard reads each, deduplicated by `st_dev`.
public sealed interface WriteRoots {
    /// The roots for the agent whose state dir is `stateDir`.
    static List<String> roots(String stateDir) {
        return List.of(stateDir, DockerRoot.PATH);
    }

    record unused() implements WriteRoots {}
}
