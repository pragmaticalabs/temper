package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.temper.v2.agent.drift.Rootless;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;


/// The filesystems the agent and its jobs write to, besides the workspace (C-AD9-FS-A), the one place that names them: the agent state
/// dir (`~temper/.temper`), the rootless `temper-docker` data root and the job's temp dir. The job unit sets `TMPDIR` to that temp dir
/// (`UnitArgv`), so the job writes where the guard measures. The disk guard reads each, deduplicated by `st_dev`.
public sealed interface WriteRoots {
    /// The job's temp dir: the value of the unit's `TMPDIR` (`UnitArgv.JOB_TEMP`, one constant for the unit and for the guard's roots).
    String JOB_TEMP = UnitArgv.JOB_TEMP;

    /// The roots for the agent whose state dir is `stateDir`.
    static List<String> roots(String stateDir) {
        return List.of(stateDir, Rootless.ROOT_DIR, JOB_TEMP);
    }

    record unused() implements WriteRoots {}
}
