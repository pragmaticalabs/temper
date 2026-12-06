package org.pragmatica.temper.v2.agent;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.adapter.WriteRoots;

import static org.assertj.core.api.Assertions.assertThat;

/// C-AD9-FS-A: the production write roots besides the workspace are the agent state dir, the rootless `temper-docker` data root and the
/// job's temp dir (`WriteRoots.JOB_TEMP`, the value the unit's `TMPDIR` carries), named in one place.
class WriteRootsTest {
    @Test
    void theRootsAreTheStateDirTheDockerDataRootAndTheJobTempDir() {
        assertThat(WriteRoots.roots("/home/temper/.temper")).containsExactly("/home/temper/.temper", "/var/lib/temper-docker", WriteRoots.JOB_TEMP);
    }
}
