package org.pragmatica.temper.v2.ops.rootio;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `root-io read --links PATH` (CTO ruling 2026-12-13, temper-install's unit marker rule): the hard-link count of a regular file, by fstat on the SAME fd the
/// trusted walk opened. Only a regular file has an answer; the walk's refusals (symlink, foreign owner, writable by others) hold as for every read.
class RootIoReadLinksTest {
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

    @Test
    void aFileWithOneLinkAnswersOne() throws Exception {
        fx.file("/etc/data", "x\n");

        var out = fx.call().run("read", "--links", "/etc/data");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).isEqualTo("1\n");
    }

    @Test
    void aFileWithASecondHardLinkAnswersTwo() throws Exception {
        var file = fx.file("/etc/data", "x\n");

        Files.createLink(fx.root.resolve("etc/other"), file);

        var out = fx.call().run("read", "--links", "/etc/data");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).as("<<st_nlink of the walked fd>>").isEqualTo("2\n");
    }

    @Test
    void aDirectoryIsRefused() throws Exception {
        var out = fx.call().run("read", "--links", "/etc");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void theRootItselfIsRefused() throws Exception {
        RootIoFixture.mode(fx.base, "rwxr-xr-x");

        var out = fx.call().root(fx.base.toString()).run("read", "--links", "/");

        assertThat(out.rc()).as("<<the empty-components branch>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void aFifoIsRefused() throws Exception {
        var fifo = fx.root.resolve("etc/pipe");

        assertThat(HermeticProcess.start(HermeticProcess.cleared(HermeticProcess.builder(List.of("/usr/bin/mkfifo", "-m", "0644", fifo.toString())))).waitFor()).isZero();

        var out = fx.call().softLimit(20).run("read", "--links", "/etc/pipe");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void aSymlinkAtTheLeafIsRefusedAndTheTargetIsNotCounted() throws Exception {
        Files.writeString(fx.decoy.resolve("data"), "EVIL\n");
        RootIoFixture.mode(fx.decoy.resolve("data"), "rw-r--r--");
        Files.createSymbolicLink(fx.root.resolve("etc/link"), fx.decoy.resolve("data"));

        var out = fx.call().run("read", "--links", "/etc/link");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void aLeafNotOwnedByTheTrustedUidIsRefused() throws Exception {
        fx.file("/etc/data", "x\n");

        var out = fx.call().seamUid(fx.uid + 1).run("read", "--links", "/etc/data");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void anAbsentPathIsAbsent() throws Exception {
        var out = fx.call().run("read", "--links", "/etc/missing");

        assertThat(out.rc()).as(out.err()).isEqualTo(ABSENT);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void noPathIsAUsageErrorThatNamesTheFlag() throws Exception {
        var out = fx.call().run("read", "--links");

        assertThat(out.rc()).isEqualTo(USAGE);
        assertThat(out.err()).contains("--links");
    }
}
