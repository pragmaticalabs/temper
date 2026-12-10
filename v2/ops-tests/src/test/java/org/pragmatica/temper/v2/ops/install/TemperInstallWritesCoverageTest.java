package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.InstallWrites;

import static org.assertj.core.api.Assertions.assertThat;


/// C-V276-R3 1 enforcer, temper-install's arm: every path its live controller and terms subcommands write (what changes in the fake root, through root-io)
/// is covered by ops/v2/lib/install-writes, the one table drift-read's S3 reads. A new temper-install target without a row is red here.
class TemperInstallWritesCoverageTest {
    @TempDir
    Path tmp;

    InstallFixture fx;

    @BeforeEach
    void fixture() throws Exception {
        fx = new InstallFixture(tmp);
    }

    @AfterEach
    void unlock() throws Exception {
        fx.unlock();
    }

    @Test
    void everyPathALiveControllerInstallWritesIsInTheTable() throws Exception {
        assertThat(InstallWrites.TABLE).as("<<the installers' one write table exists>>").exists();

        var release = InstallFixture.release(InstallFixture.files());
        var zip = fx.publish(release.zip(), release.sha());
        var before = InstallWrites.snapshot(fx.root);
        var out = fx.controller(zip, release.sha(), "--live");

        assertThat(out.rc()).as("<<RUN-CRASH controller live rc>> %s", out.out()).isZero();
        assertCovered("controller", before);
    }

    /// #310 (CTO Q3): `terms` only checks; the provisioner is the one writer of LIB. A live terms run writes nothing (LIB/terms absent: REFUSE; the provisioner's: SKIP),
    /// and the table's LIB row names exactly one installer.
    @Test
    void aLiveTermsRunWritesNothingAndLibHasOneWriter() throws Exception {
        var before = InstallWrites.snapshot(fx.root);
        var absent = fx.terms(fx.tip(), "--live");

        assertThat(absent.rc()).as("<<terms absent rc>> %s", absent.out()).isEqualTo(3);
        assertThat(InstallWrites.written(before, InstallWrites.snapshot(fx.root))).as("<<terms absent writes nothing>>").isEmpty();

        fx.placeTermsAsTheProvisioner(fx.tip());

        var placed = InstallWrites.snapshot(fx.root);
        var skip = fx.terms(fx.tip(), "--live");

        assertThat(skip.rc()).as("<<terms placed rc>> %s", skip.out()).isZero();
        assertThat(InstallWrites.written(placed, InstallWrites.snapshot(fx.root))).as("<<terms placed writes nothing>>").isEmpty();
        assertThat(java.nio.file.Files.readAllLines(InstallWrites.TABLE)).as("<<LIB's one writer is the provisioner>>")
                                                                          .contains("/usr/local/lib/temper-v2 tree provision", "/usr/local/lib/temper-v2.prev tree provision");
    }

    private void assertCovered(String sub, Map<String, String> before) throws Exception {
        var written = InstallWrites.written(before, InstallWrites.snapshot(fx.root));

        assertThat(written).as("<<the live %s run wrote something>>", sub).isNotEmpty();
        assertThat(InstallWrites.uncovered(written)).as("<<temper-install %s writes outside install-writes>> of %s", sub, written).isEmpty();
    }
}
