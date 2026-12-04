package org.pragmatica.temper.dist.provision;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// S3 (fixlist-bb5-r1): temper.slice has ONE writer, seed-host (bigbang-plan section 2 S5: Q/S, MemoryMax and `Delegate=yes`). The provisioner writes
/// the user-<T> drop-in only. The fake seed-host (`seed.faithful`) writes the slice and records what it found there when it started, so
/// "who wrote it first" is read from the trace, not from the provisioner's own report.
class ProvisionSliceTest {
    @TempDir
    Path work;

    @Test
    void temperSliceIsAbsentWhenSeedHostStartsAndIsSeedHostsResultAtTheEnd() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.flag("seed.faithful");

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<RUN-CRASH S3 rc>> %s", r.out()).isZero();
        assertThat(f.traceText()).as("<<S3 the provisioner wrote temper.slice before seed-host>>").contains("seed-host sees temper.slice absent");

        var slice = Files.readString(f.root.resolve("etc/systemd/system/temper.slice"));

        assertThat(slice).as("<<S3 the slice at the end is seed-host's>>").contains("MemoryMax=seed").contains("Delegate=yes");
    }

    @Test
    void anExistingTemperSliceIsNeverOverwrittenByTheProvisioner() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var foreign = "[Unit]\nDescription=somebody else's slice\n\n[Slice]\nMemoryMax=1G\n";

        f.plant("etc/systemd/system/temper.slice", foreign);

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        if (r.rc() == 3) {
            assertThat(f.snapshot()).as("<<S3 foreign slice, refused: root unchanged>>").isEqualTo(before);

            return;
        }

        assertThat(r.rc()).as("<<S3 foreign slice rc>> %s", r.out()).isZero();
        assertThat(f.traceText()).as("<<S3 the provisioner overwrote a foreign temper.slice>>").contains("seed-host sees temper.slice " + ProvisionScenarios.md5(foreign));
    }
}
