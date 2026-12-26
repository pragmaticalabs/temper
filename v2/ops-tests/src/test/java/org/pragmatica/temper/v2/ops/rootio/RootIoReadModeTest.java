package org.pragmatica.temper.v2.ops.rootio;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// `root-io read --mode PATH` (C-B5-KEYS-MODE 2): the mode and the owner uid of a file or directory, taken by fstat on the SAME fd the trusted
/// walk opened (one resolution, nothing followed). It answers `MODE UID`, MODE four octal digits with the special bits. Every test names the
/// line of `print_mode` / `cmd_read` it pins, so a mutant of that line has a killer.
class RootIoReadModeTest {
    static final int OK = 0;
    static final int USAGE = 2;
    static final int ABSENT = 10;
    static final int REFUSE = 12;

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
    }

    @ParameterizedTest(name = "a file of mode {0} answers {1}")
    @CsvSource({"rw-r--r--,0644", "rw-------,0600", "rwxr-xr-x,0755", "r--r--r--,0444", "rw-r-----,0640"})
    void aRegularFileAnswersItsModeAndOwner(String symbolic, String octal) throws Exception {
        var file = fx.file("/etc/data", "x\n");

        RootIoFixture.mode(file, symbolic);
        var out = fx.call().run("read", "--mode", "/etc/data");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).as("<<MODE four octal digits then the owner uid>>").isEqualTo(octal + " " + fx.uid + "\n");
    }

    @Test
    void theSpecialBitsAreInTheAnswer() throws Exception {
        var file = fx.file("/etc/suid", "x\n");

        HermeticProcess.start(HermeticProcess.cleared(HermeticProcess.builder(List.of("/bin/chmod", "4755", file.toString())))).waitFor();
        var out = fx.call().run("read", "--mode", "/etc/suid");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).as("<<st_mode & 07777, not & 0777>>").isEqualTo("4755 " + fx.uid + "\n");
    }

    @Test
    void aDirectoryAnswersItsMode() throws Exception {
        var out = fx.call().run("read", "--mode", "/etc");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).as("<<a directory leaf>>").isEqualTo("0755 " + fx.uid + "\n");
    }

    @Test
    void theRootItselfAnswers() throws Exception {
        var out = fx.call().run("read", "--mode", "/");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).as("<<the empty-components branch>>").isEqualTo("0755 " + fx.uid + "\n");
    }

    /// `--root` = the seam anchor leaves no components after the root, which is the only way to reach the empty-components branch of `read`
    /// (the fixture's own root sits one directory below its anchor, so theRootItselfAnswers walks to a leaf and never reaches it: md-M14, md-M17).
    @Test
    void theAnchorTakenAsTheRootAnswersByTheEmptyComponentsBranch() throws Exception {
        RootIoFixture.mode(fx.base, "rwxr-xr-x");

        var out = fx.call().root(fx.base.toString()).run("read", "--mode", "/");

        assertThat(out.rc()).as("<<the empty-components branch answers>> " + out.err()).isEqualTo(OK);
        assertThat(out.out()).as("<<the empty-components branch prints the directory's own mode>>").isEqualTo("0755 " + fx.uid + "\n");
    }

    @Test
    void readModeWithoutExactlyOnePathIsAUsageErrorThatNamesTheModeFlag() throws Exception {
        var none = fx.call().run("read", "--mode");
        var two = fx.call().run("read", "--mode", "/etc/a", "/etc/b");

        assertThat(none.rc()).as("<<no path>> " + none.err()).isEqualTo(2);
        assertThat(none.err()).as("<<the usage line names --mode>>").contains("--mode");
        assertThat(two.rc()).as("<<two paths>> " + two.err()).isEqualTo(2);
        assertThat(two.out()).isEmpty();
    }

    @Test
    void anAbsentPathIsAbsentAndPrintsNothing() throws Exception {
        var out = fx.call().run("read", "--mode", "/etc/missing");

        assertThat(out.rc()).as(out.err()).isEqualTo(ABSENT);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void aSymlinkAtTheLeafIsRefusedAndTheTargetModeIsNotPrinted() throws Exception {
        Files.writeString(fx.decoy.resolve("data"), "EVIL\n");
        RootIoFixture.mode(fx.decoy.resolve("data"), "rw-r--r--");
        Files.createSymbolicLink(fx.root.resolve("etc/link"), fx.decoy.resolve("data"));

        var out = fx.call().run("read", "--mode", "/etc/link");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).as("<<no follow>>").isEmpty();
    }

    @Test
    void aFifoAtTheLeafIsRefused() throws Exception {
        // mode 0644 given outright: with the host's default (0666 less a 0002 umask) the walk's group/other-writable check refuses the FIFO
        // before print_mode's own guard is reached, and the guard goes untested (md-M01-guard-off survived on cloudbb-9 for that reason)
        var fifo = fx.root.resolve("etc/pipe");
        var made = HermeticProcess.start(HermeticProcess.cleared(HermeticProcess.builder(List.of("/usr/bin/mkfifo", "-m", "0644", fifo.toString())))).waitFor();

        assertThat(made).as("mkfifo").isZero();
        var out = fx.call().softLimit(20).run("read", "--mode", "/etc/pipe");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).as("<<only a file or a directory has a mode answer>>").isEmpty();
    }

    @Test
    void aLeafWritableByOthersIsRefusedByTheWalkAndNothingIsPrinted() throws Exception {
        var file = fx.file("/etc/loose", "x\n");

        RootIoFixture.mode(file, "rw-rw-rw-");
        var out = fx.call().run("read", "--mode", "/etc/loose");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void aLeafNotOwnedByTheTrustedUidIsRefusedAndNothingIsPrinted() throws Exception {
        fx.file("/etc/data", "x\n");

        var out = fx.call().seamUid(fx.uid + 1).run("read", "--mode", "/etc/data");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void aComponentSwappedForASymlinkBetweenTwoStepsIsRefusedAndTheDecoyModeIsNotPrinted() throws Exception {
        fx.file("/etc/sub/data", "GOOD\n");
        Files.writeString(fx.decoy.resolve("data"), "EVIL\n");
        RootIoFixture.mode(fx.decoy.resolve("data"), "rw-r--r--");

        var out = fx.call().swap("sub", fx.decoy).run("read", "--mode", "/etc/sub/data");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void aTrailingSlashOnAFileNameIsRefused() throws Exception {
        fx.file("/etc/data", "x\n");

        var out = fx.call().run("read", "--mode", "/etc/data/");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void noPathIsAUsageErrorAndTwoPathsToo() throws Exception {
        assertThat(fx.call().run("read", "--mode").rc()).isEqualTo(USAGE);
        assertThat(fx.call().run("read", "--mode", "/etc", "/etc").rc()).isEqualTo(USAGE);
    }

    @Test
    void theModeAnswerNeverChangesTheHost() throws Exception {
        var file = fx.file("/etc/data", "x\n");
        var before = Files.getPosixFilePermissions(file);

        fx.call().run("read", "--mode", "/etc/data");

        assertThat(Files.getPosixFilePermissions(file)).isEqualTo(before);
        assertThat(Files.readString(file)).isEqualTo("x\n");
    }
}
