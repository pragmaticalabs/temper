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
        var before = fx.snapshot();
        var out = fx.terms(fx.tip());

        assertThat(out.rc()).as(out.out()).isEqualTo(0);
        assertThat(out.out()).contains("plan terms", "DRY");
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void aLiveRunInstallsTheCommitsBytesRootOwnedUnderLibTerms() throws Exception {
        var out = fx.terms(fx.tip(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(0);
        assertThat(terms).hasContent(InstallFixture.TERMS_BODY);
        assertThat(fx.mode(terms)).isEqualTo("rwxr-xr-x");
        assertThat(Files.getAttribute(terms, "unix:uid").toString()).as("<<owned by the trusted user, never by temper>>").isEqualTo(fx.uid);
        assertThat(fx.snapshot().stream().filter(s -> s.contains("temper-terms")).toList()).as("<<the one place>>").hasSize(1);
    }

    @Test
    void theInstalledBytesAreTheCommitsNotTheWorkingTrees() throws Exception {
        var tip = fx.tip();

        Files.writeString(fx.src.resolve(InstallFixture.TERMS_SUBDIR + "/temper-terms"), "#!/bin/sh\necho working tree, not committed\n");
        assertThat(fx.terms(tip, "--live").rc()).isEqualTo(0);
        assertThat(terms).hasContent(InstallFixture.TERMS_BODY);
    }

    @Test
    void aSecondRunSkips() throws Exception {
        assertThat(fx.terms(fx.tip(), "--live").rc()).isEqualTo(0);

        var before = fx.snapshot();
        var out = fx.terms(fx.tip(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(0);
        assertThat(out.out()).contains("skip terms");
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void anInstalledTermsThatDiffersFromTheCommitIsRefusedAndKept() throws Exception {
        assertThat(fx.terms(fx.tip(), "--live").rc()).isEqualTo(0);

        var next = fx.commitTerms("#!/usr/bin/python3 -IS\n# another temper-terms\n");
        var before = fx.snapshot();
        var out = fx.terms(next, "--live");

        assertThat(out.rc()).as("<<REFUSED: no upgrade path, the provisioner's rule>> " + out.out()).isEqualTo(REFUSED);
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

    // ---- C-V269-R1 F3: an interrupted install is completed by the rerun or refused with the recovery named; never a wedge --------------------------------

    private Path libTerms() {
        return fx.root.resolve(InstallFixture.LIB + "/terms");
    }

    @Test
    void anEmptyLibTermsLeftByAKilledInstallIsCompletedByTheRerun() throws Exception {
        InstallFixture.dir(libTerms());  // the kill came after root-io made the directory, before it wrote the first file

        var out = fx.terms(fx.tip(), "--live");

        assertThat(out.rc()).as("<<the rerun completes it>> " + out.out()).isEqualTo(0);
        assertThat(terms).hasContent(InstallFixture.TERMS_BODY);
        assertThat(fx.terms(fx.tip(), "--live").out()).as("<<and the next run skips>>").contains("skip terms");
    }

    @Test
    void aLibTermsHoldingPartOfTheCommitIsCompletedByTheRerun() throws Exception {
        Files.writeString(fx.src.resolve(InstallFixture.TERMS_SUBDIR + "/second.py"), "# second\n");
        fx.git("add", ".");
        fx.git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "two files");

        var tip = fx.tip();

        assertThat(fx.terms(tip, "--live").rc()).isEqualTo(0);
        Files.delete(libTerms().resolve("second.py"));  // the kill came between the two files

        var out = fx.terms(tip, "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(0);
        assertThat(libTerms().resolve("second.py")).hasContent("# second\n");
    }

    @Test
    void aLibTermsHoldingAFileTheCommitDoesNotHoldIsRefusedNamingTheRecovery() throws Exception {
        InstallFixture.dir(libTerms());
        Files.writeString(libTerms().resolve("foreign"), "x");
        Files.setPosixFilePermissions(libTerms().resolve("foreign"), java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));

        var before = fx.snapshot();
        var out = fx.terms(fx.tip(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(REFUSED);
        assertThat(out.out()).as("<<the recovery is named>>").contains("foreign", "rm -r", InstallFixture.LIB + "/terms");
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void aLibTermsWhoseFileDiffersIsRefusedNamingTheRecovery() throws Exception {
        assertThat(fx.terms(fx.tip(), "--live").rc()).isEqualTo(0);

        var next = fx.commitTerms("#!/usr/bin/python3 -IS\n# another temper-terms\n");
        var out = fx.terms(next, "--live");

        assertThat(out.rc()).isEqualTo(REFUSED);
        assertThat(out.out()).contains("rm -r", InstallFixture.LIB + "/terms");
    }

    @Test
    void anInstallThatDoesNotReadBackIsAFailure() throws Exception {
        fx.wrapRootIo("""
                for a in "$@"; do [ "$a" = install-from-commit ] && { echo "installed 0 files (test hook)"; exit 0; }; done
                exec "$(dirname "$0")/root-io.real" "$@"
                """);

        var out = fx.terms(fx.tip(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(4);
        assertThat(out.out()).contains("does not read back");
    }
}
