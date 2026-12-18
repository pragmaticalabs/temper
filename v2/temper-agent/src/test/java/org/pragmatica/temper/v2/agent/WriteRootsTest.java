package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.adapter.WriteRoots;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;

import static org.assertj.core.api.Assertions.assertThat;

/// C-AD9-FS-A: the production write roots besides the workspace are the agent state dir and the rootless `temper-docker` data root, named in one place. The job's temp dir is no root of its own and `/tmp` is none
/// (#471): the temp dir lies under the state dir (`UnitArgv.Layout.jobs`), whose filesystem the guard reads.
class WriteRootsTest {
    @Test
    void theRootsAreTheStateDirAndTheDockerDataRoot() {
        assertThat(WriteRoots.roots("/home/temper/.temper")).containsExactly("/home/temper/.temper", "/var/lib/temper-docker");
    }

    @Test
    void theJobTempDirLiesUnderTheStateDirRootTheGuardMeasures() {
        var state = "/home/temper/.temper";
        var layout = UnitArgv.Layout.layout(state + "/ws", state + "/mirror", state + "/out");

        assertThat(Path.of(layout.jobs())).startsWith(Path.of(WriteRoots.roots(state).getFirst()));
        assertThat(WriteRoots.roots(state)).doesNotContain("/tmp");
    }
}
