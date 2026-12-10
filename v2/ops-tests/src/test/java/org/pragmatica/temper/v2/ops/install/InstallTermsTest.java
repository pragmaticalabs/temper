package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper-install terms --src SRC --tip TIP` (INSTALL C3, plan section 3 I7): `LIB/terms` holds temper-terms from the commit `v2/temper-terms/src/main/python`, installed by
/// root-io from git objects (never the working tree), root-owned, so root never runs the temper-owned copy under `~/.temper/agent/`. Exit codes as the controller.
class InstallTermsTest {
    static final int REFUSED = 3;

    @TempDir
    Path tmp;

    InstallFixture fx;
    Path terms;

    @BeforeEach
    void fixture() throws Exception {
        fx = new InstallFixture(tmp);
        terms = fx.root.resolve(InstallFixture.LIB + "/terms/temper-terms");
    }

    @AfterEach
    void unlock() throws Exception {
        fx.unlock();
    }

    @Test
    void aDryRunNamesTheStepAndWritesNothing() throws Exception {
        fx.placeTermsAsTheProvisioner(fx.tip());

        var before = fx.snapshot();
        var out = fx.terms(fx.tip());

        assertThat(out.rc()).as(out.out()).isEqualTo(0);
        assertThat(out.out()).contains("plan terms", "DRY");
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    /// #310 (CTO Q3): the provisioner is the only writer of LIB. A live run with LIB/terms absent is refused and writes nothing (before: it installed it in place).
    @Test
    void aLiveRunWithLibTermsAbsentIsRefusedAndWritesNothing() throws Exception {
        var before = fx.snapshot();
        var out = fx.terms(fx.tip(), "--live");

        assertThat(out.rc()).as("<<terms absent: REFUSED, never installed in place>> " + out.out()).isEqualTo(REFUSED);
        assertThat(out.out()).contains("temper-provision");
        assertThat(terms).doesNotExist();
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void theCheckReadsTheCommitNotTheWorkingTree() throws Exception {
        var tip = fx.tip();

        fx.placeTermsAsTheProvisioner(tip);
        Files.writeString(fx.src.resolve(InstallFixture.TERMS_SUBDIR + "/temper-terms"), "#!/bin/sh\necho working tree, not committed\n");

        var out = fx.terms(tip, "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(0);
        assertThat(out.out()).contains("skip terms");
        assertThat(terms).hasContent(InstallFixture.TERMS_BODY);
    }

    @Test
    void theProvisionersTermsSkip() throws Exception {
        fx.placeTermsAsTheProvisioner(fx.tip());

        var before = fx.snapshot();
        var out = fx.terms(fx.tip(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(0);
        assertThat(out.out()).contains("skip terms");
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void anInstalledTermsThatDiffersFromTheCommitIsRefusedAndKept() throws Exception {
        fx.placeTermsAsTheProvisioner(fx.tip());

        var next = fx.commitTerms("#!/usr/bin/python3 -IS\n# another temper-terms\n");
        var before = fx.snapshot();
        var out = fx.terms(next, "--live");

        assertThat(out.rc()).as("<<REFUSED: LIB changes only by the provisioner's move>> " + out.out()).isEqualTo(REFUSED);
        assertThat(out.out()).contains("temper-provision");
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void aLibTermsThatIsALinkIntoATemperWritableDirectoryIsRefusedAndTheTargetUntouched() throws Exception {
        var elsewhere = InstallFixture.dir(fx.root.resolve("home/temper/.temper/agent"));

        Files.createSymbolicLink(fx.root.resolve(InstallFixture.LIB + "/terms"), Path.of("/home/temper/.temper/agent"));

        var before = fx.snapshot();
        var out = fx.terms(fx.tip(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(REFUSED);
        assertThat(elsewhere.resolve("temper-terms")).doesNotExist();
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void aMissingLibIsRefusedNothingCreatesTheInstalledTree() throws Exception {
        Files.delete(fx.root.resolve(InstallFixture.LIB));

        var before = fx.snapshot();
        var out = fx.terms(fx.tip(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(REFUSED);
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void aCommitWithoutTemperTermsIsRefused() throws Exception {
        fx.git("rm", "-q", "-r", InstallFixture.TERMS_SUBDIR);
        fx.git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "no terms");

        var before = fx.snapshot();
        var out = fx.terms(fx.tip(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(REFUSED);
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void aCommitThatTheSourceDoesNotHoldIsRefused() throws Exception {
        var before = fx.snapshot();
        var out = fx.terms("1".repeat(40), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(REFUSED);
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    // ---- #310 (CTO Q3): a partial or foreign LIB/terms is never completed or rewritten here: REFUSE, nothing written ---------------------------------------------

    private Path libTerms() {
        return fx.root.resolve(InstallFixture.LIB + "/terms");
    }

    private void refusedUnchanged(String tip) throws Exception {
        var before = fx.snapshot();
        var out = fx.terms(tip, "--live");

        assertThat(out.rc()).as("<<REFUSED, never completed in place>> " + out.out()).isEqualTo(REFUSED);
        assertThat(out.out()).contains("temper-provision");
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void anEmptyLibTermsIsRefusedNeverCompleted() throws Exception {
        InstallFixture.dir(libTerms());
        refusedUnchanged(fx.tip());
    }

    @Test
    void aLibTermsHoldingPartOfTheCommitIsRefusedNeverCompleted() throws Exception {
        Files.writeString(fx.src.resolve(InstallFixture.TERMS_SUBDIR + "/second.py"), "# second\n");
        fx.git("add", ".");
        fx.git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "two files");

        var tip = fx.tip();

        fx.placeTermsAsTheProvisioner(tip);
        Files.delete(libTerms().resolve("second.py"));
        refusedUnchanged(tip);
        assertThat(libTerms().resolve("second.py")).doesNotExist();
    }

    @Test
    void aLibTermsHoldingAFileTheCommitDoesNotHoldIsRefused() throws Exception {
        fx.placeTermsAsTheProvisioner(fx.tip());
        Files.writeString(libTerms().resolve("foreign"), "x");
        Files.setPosixFilePermissions(libTerms().resolve("foreign"), java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));
        refusedUnchanged(fx.tip());
    }
}
