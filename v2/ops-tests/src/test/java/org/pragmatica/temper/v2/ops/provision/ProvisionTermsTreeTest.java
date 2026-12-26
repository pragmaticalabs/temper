package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;

/// B1 of #284 (C-V2-LAYOUT): seed-host runs temper-terms from LIB/terms and the wrapper from LIB/lib, so the provisioner installs the commit's temper-terms tree
/// into LIB/terms after the ops/v2 tree and before seed-host (`temper-install terms` refuses until LIB exists). Same predicate as temper-install's plan_terms.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class ProvisionTermsTreeTest {
    private static final String PROGRAM = "usr/local/lib/temper-v2/terms/temper-terms";
    private static final String STAND_IN = ProvisionFixture.TERMS_STAND_IN;

    @TempDir
    Path work;

    @Test
    void aFreshRunInstallsTheTermsTreeBeforeSeedHostRunsAndSeedHostFindsIt() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<RUN-CRASH terms-tree fresh>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<terms-tree on a fresh host: LIB/terms arrives with the first LIB move (v310: never in place)>>")
                           .containsPattern("plan terms-tree\\s+SKIP\\s+installed with the LIB move");
        assertThat(r.out().indexOf("plan terms-tree")).as("<<terms-tree is planned after gate-files and before seed-host>>").isGreaterThan(r.out().indexOf("plan gate-files"))
                                                      .isLessThan(r.out().indexOf("plan seed-host"));
        assertThat(Files.readString(f.root.resolve(PROGRAM))).as("<<terms-tree the program is the commit's>>").isEqualTo(STAND_IN);
        assertThat(Files.isExecutable(f.root.resolve(PROGRAM))).as("<<terms-tree mode from git>>").isTrue();
        assertThat(f.traceText()).as("<<terms-tree seed-host ran with LIB/terms/temper-terms installed>>").containsPattern("seed-host sees temper-terms [0-9a-f]{32}")
                                 .doesNotContain("seed-host sees temper-terms absent");
    }

    @Test
    void aRerunReadsSkip() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("<<RUN-CRASH terms-tree rerun setup>>").isZero();

        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<RUN-CRASH terms-tree rerun>> %s", r.out()).isZero();
        assertThat(r.out()).as("<<terms-tree is SKIP on the second run>>").containsPattern("plan terms-tree\\s+SKIP");
    }

    @Test
    void aForeignByteInTheInstalledProgramIsRefusedAndNothingChanges() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant(PROGRAM, "#!/bin/sh\n# not ours\n");
        f.chmod(PROGRAM, "rwxr-xr-x");
        assertRefused(f);
    }

    @Test
    void aNameTheCommitDoesNotHoldInLibTermsIsRefusedAndNothingChanges() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant("usr/local/lib/temper-v2/terms/extra", "x\n");
        assertRefused(f);
    }

    @Test
    void aProgramWithAnotherModeIsRefusedAndNothingChanges() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.plant(PROGRAM, STAND_IN);
        f.chmod(PROGRAM, "rw-r--r--");
        assertRefused(f);
    }

    @Test
    void aCommitWithoutTheTermsTreeIsRefusedBeforeAnyWrite() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.removeTermsTree();

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<terms-tree absent from the commit rc>> %s", r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<terms-tree absent from the commit: root unchanged>>").isEqualTo(before);
    }

    /// The paths the installers write and the paths seed-host reads are one set (the B1 defect: seed-host named LIB paths no installer writes).
    @Test
    void seedHostNamesTheTermsProgramAndTheWrapperWhereTheInstallersPutThem() throws Exception {
        var seedHost = Files.readString(Path.of("..", "..", "ops", "v2", "provision", "seed-host").toAbsolutePath().normalize());
        var install = Files.readString(Path.of("..", "..", "ops", "v2", "install", "temper-install").toAbsolutePath().normalize());
        var lib = "/usr/local/lib/temper-v2";

        assertThat(install).as("<<layout temper-install installs the program at LIB/terms>>").contains("\"temper-terms\": LIB + \"/terms/temper-terms\"");
        assertThat(Pattern.compile("\"temper-terms\": \"" + lib + "/terms/temper-terms\"").matcher(seedHost).find()).as("<<layout seed-host runs LIB/terms/temper-terms>>").isTrue();
        assertThat(seedHost).as("<<layout seed-host names the wrapper at LIB/lib/dockerd-narrow (ops/v2/lib/dockerd-narrow of the commit)>>")
                            .contains("WRAPPER = \"" + lib + "/lib/dockerd-narrow\"");
        assertThat(Files.exists(Path.of("..", "..", "ops", "v2", "lib", "dockerd-narrow").toAbsolutePath().normalize())).isTrue();
        assertThat(seedHost).as("<<layout seed-host puts the busctl shim dir (#512) first on temper-docker's PATH at LIB/lib/busctl-shim>>")
                            .contains("SHIM_DIR = \"" + lib + "/lib/busctl-shim\"");
        assertThat(Files.exists(Path.of("..", "..", "ops", "v2", "lib", "busctl-shim", "busctl").toAbsolutePath().normalize())).isTrue();
    }

    private static void assertRefused(ProvisionFixture f) throws Exception {
        var before = f.snapshot();
        var traceBefore = f.traceText();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<terms-tree foreign rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<terms-tree foreign names the step>>").containsPattern("terms-tree\\s+REFUSE");
        assertThat(f.snapshot()).as("<<terms-tree foreign: root unchanged>>").isEqualTo(before);
        assertThat(f.traceText()).as("<<terms-tree foreign: no tool called>>").isEqualTo(traceBefore);
    }
}
