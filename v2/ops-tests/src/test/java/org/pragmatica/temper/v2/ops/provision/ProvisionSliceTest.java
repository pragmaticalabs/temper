package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;


/// S3 (fixlist-bb5-r1): temper.slice has ONE writer, seed-host (bigbang-plan section 2 S5: Q/S, MemoryMax and `Delegate=yes`). The provisioner writes
/// the user-<T> drop-in only. The fake seed-host (`seed.faithful`) writes the slice and records what it found there when it started, so
/// "who wrote it first" is read from the trace, not from the provisioner's own report.
class ProvisionSliceTest {
    @TempDir
    Path work;

    @Test
    void temperSliceIsAbsentWhenSeedHostStartsAndIsSeedHostsResultAtTheEnd() throws Exception {
        ProvisionScenarios.sliceIsSeedHostsAlone(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void anExistingTemperSliceIsNeverOverwrittenByTheProvisioner() throws Exception {
        ProvisionScenarios.foreignSliceIsNeverOverwritten(ProvisionFixture.SCRIPT, work);
    }
}
