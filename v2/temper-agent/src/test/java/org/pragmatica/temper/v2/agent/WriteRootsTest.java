package org.pragmatica.temper.v2.agent;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.adapter.WriteRoots;

import static org.assertj.core.api.Assertions.assertThat;

/// C-AD9-FS-A: the production write roots besides the workspace are the agent state dir, the rootless `temper-docker` data root and the
/// named in one place. The job's temp dir and home are not roots of their own (#471): they lie under the workspace, which the guard measures as `GuardTerms.workspace`.
class WriteRootsTest {
    @Test
    void theRootsAreTheStateDirAndTheDockerDataRoot() {
        assertThat(WriteRoots.roots("/home/temper/.temper")).containsExactly("/home/temper/.temper", "/var/lib/temper-docker");
    }
}
