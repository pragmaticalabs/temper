package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `ops/v2/lib/root-io`, the one place a root-run v2 ops script reads as trusted or writes (C-ROOT-IO, round 2). Exit codes: 0 ok / READ,
/// 2 usage, 10 ABSENT, 11 UNREADABLE, 12 REFUSE, 13 FAIL. Every test is one failure input of a ruling condition against a fake host
/// ([RootIoFixture], seam documented there); the name of the test is the input.
///
/// 1. walk: no check-then-open (swap between two steps -> REFUSE, nothing written), root-owned, not group/other-writable, no symlink.
/// 2. trust anchor: root-io's own chain passes the same check; it is invoked by an absolute path, never found by PATH. (There is no
///    caller check: only a root process can run root-io as root, and it could do what root-io does without it.)
/// 3. one reader per kind: a host command's documented absent code is ABSENT, any other failure is UNREADABLE.
/// S2: install-from-commit installs the tree of a commit and nothing from the working tree.
class RootIoTest {
    static final int OK = 0;
    static final int USAGE = 2;
    static final int ABSENT = 10;
    static final int UNREADABLE = 11;
    static final int REFUSE = 12;
    static final int FAIL = 13;

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws IOException {
        fx = new RootIoFixture(tmp);
    }

    private void assumeUnprivileged() {
        Assumptions.assumeTrue(fx.uid != 0, "SKIPPED: running as uid 0, so a mode-000 file is still readable");
    }

    // ---- read: READ / ABSENT / UNREADABLE are three answers ------------------------------------------------------------------

    @Test
    void read_presentFile_isReadWithRc0() throws Exception {
        fx.file("/etc/passwd", "root:x:0:0\n");

        var out = fx.call().run("read", "/etc/passwd");

        assertThat(out.rc()).isEqualTo(OK);
        assertThat(out.out()).isEqualTo("root:x:0:0\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/etc/missing", "/nodir/deeper/file", "/etc/passwd/under-a-file"})
    void read_missingPath_isAbsent(String path) throws Exception {
        fx.file("/etc/passwd", "x\n");

        var out = fx.call().run("read", path);

        assertThat(out.rc()).as(out.err()).isEqualTo(ABSENT);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void read_unreadableFile_isUnreadable_neverAbsent() throws Exception {
        assumeUnprivileged();
        var file = fx.file("/etc/secret", "x\n");

        RootIoFixture.mode(file, "---------");
        var out = fx.call().run("read", "/etc/secret");

        assertThat(out.rc()).as(out.err()).isEqualTo(UNREADABLE);
        assertThat(out.err()).contains("UNREADABLE");
    }

    @Test
    void read_unreadableDirectoryInTheChain_isUnreadable_neverAbsent() throws Exception {
        assumeUnprivileged();
        fx.file("/etc/locked/inner", "x\n");
        var locked = fx.root.resolve("etc/locked");

        RootIoFixture.mode(locked, "---------");
        try {
            var out = fx.call().run("read", "/etc/locked/inner");

            assertThat(out.rc()).as(out.err()).isEqualTo(UNREADABLE);
        } finally {
            RootIoFixture.mode(locked, "rwxr-xr-x");
        }
    }

    @Test
    void read_aDirectoryAtTheLeaf_isUnreadable() throws Exception {
        var out = fx.call().run("read", "/etc");

        assertThat(out.rc()).as(out.err()).isEqualTo(UNREADABLE);
    }

    // ---- 1. the walk: owner, mode, symlink, swap -----------------------------------------------------------------------------

    @Test
    void read_notOwnedByTheTrustedUid_isRefused_andNothingIsPrinted() throws Exception {
        fx.file("/etc/passwd", "x\n");

        var out = fx.call().seamUid(fx.uid + 1).run("read", "/etc/passwd");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
        assertThat(out.err()).contains("REFUSE").contains("owner");
    }

    @ParameterizedTest
    @CsvSource({"dir,rwxrwxr-x", "dir,rwxr-xrwx", "dir,rwxr-x---", "leaf,rw-r-----", "leaf,rw-rw-r--", "leaf,rw-r--rw-"})
    void read_groupOrOtherWritableComponent_isRefused(String where, String mode) throws Exception {
        var file = fx.file("/etc/sub/data", "x\n");
        var target = where.equals("dir") ? file.getParent() : file;
        var writable = mode.charAt(4) == 'w' || mode.charAt(7) == 'w';

        RootIoFixture.mode(target, mode);
        var out = fx.call().run("read", "/etc/sub/data");

        assertThat(out.rc()).as(where + " " + mode + " " + out.err()).isEqualTo(writable ? REFUSE : OK);
        if (writable) {
            assertThat(out.out()).isEmpty();
            assertThat(out.err()).contains("writable");
        }
    }

    @Test
    void read_symlinkAsADirectoryComponent_isRefused_andTheTargetIsNotRead() throws Exception {
        Files.writeString(fx.decoy.resolve("data"), "EVIL\n");
        Files.createSymbolicLink(fx.root.resolve("etc/link"), fx.decoy);

        var out = fx.call().run("read", "/etc/link/data");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).doesNotContain("EVIL");
        assertThat(out.err()).contains("symlink");
    }

    @Test
    void read_symlinkAtTheLeaf_isRefused() throws Exception {
        Files.writeString(fx.decoy.resolve("data"), "EVIL\n");
        Files.createSymbolicLink(fx.root.resolve("etc/passwd"), fx.decoy.resolve("data"));

        var out = fx.call().run("read", "/etc/passwd");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).doesNotContain("EVIL");
    }

    @Test
    void read_aComponentSwappedForASymlinkBetweenTwoSteps_isRefused_andTheDecoyIsNotRead() throws Exception {
        fx.file("/etc/sub/data", "GOOD\n");
        Files.writeString(fx.decoy.resolve("data"), "EVIL\n");

        var out = fx.call().swap("sub", fx.decoy).run("read", "/etc/sub/data");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).doesNotContain("EVIL").doesNotContain("GOOD");
        assertThat(Files.isSymbolicLink(fx.root.resolve("etc/sub"))).as("the hook did swap the component").isTrue();
    }

    @Test
    void read_aSecondComponentNamedLikeTheSwapped_isNotConfusedWithIt() throws Exception {
        fx.file("/etc/other/data", "x\n");

        var out = fx.call().swap("sub", fx.decoy).run("read", "/etc/other/data");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.isSymbolicLink(fx.root.resolve("etc/sub"))).isFalse();
    }

    @Test
    void read_anAbsentComponentBehindAnUntrustedOne_isRefused_notAbsent() throws Exception {
        Files.createDirectories(fx.root.resolve("etc/loose"));
        RootIoFixture.mode(fx.root.resolve("etc/loose"), "rwxrwxrwx");

        var out = fx.call().run("read", "/etc/loose/missing");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
    }

    @Test
    void exists_answersPresentAbsent_andRefusesALinkWithoutFollowingIt() throws Exception {
        fx.file("/etc/passwd", "x\n");
        Files.createSymbolicLink(fx.root.resolve("etc/link"), fx.root.resolve("nowhere"));

        assertThat(fx.call().run("read", "--exists", "/etc/passwd").rc()).isEqualTo(OK);
        assertThat(fx.call().run("read", "--exists", "/etc/missing").rc()).isEqualTo(ABSENT);
        assertThat(fx.call().run("read", "--exists", "/etc/link").rc()).as("a link is refused like read refuses it, never reported present").isEqualTo(REFUSE);
        assertThat(fx.call().run("read", "--exists", "/no/dir/x").rc()).isEqualTo(ABSENT);
    }

    @Test
    void list_printsSortedNames_andRefusesAnUntrustedDirectory() throws Exception {
        fx.file("/etc/d/b", "x");
        fx.file("/etc/d/a", "x");

        var out = fx.call().run("read", "--list", "/etc/d");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).isEqualTo("a\nb\n");
        RootIoFixture.mode(fx.root.resolve("etc/d"), "rwxrwxr-x");
        assertThat(fx.call().run("read", "--list", "/etc/d").rc()).isEqualTo(REFUSE);
        assertThat(fx.call().run("read", "--list", "/etc/none").rc()).isEqualTo(ABSENT);
    }

    /// C-R1-STOCK F3: the stock /var/spool/cron/crontabs is root:crontab 1730. The trust rule keeps its invariant, no component (the leaf included) that
    /// anything but root can write, so the provisioner reads the crontab owners another way; the rule is NOT relaxed for a group-writable directory.
    @Test
    void list_theStockCrontabsMode1730_isRefused_theRuleIsNotRelaxed() throws Exception {
        fx.file("/etc/crontabs/backup", "x");
        Files.setAttribute(fx.root.resolve("etc/crontabs"), "unix:mode", 01730);

        var out = fx.call().run("read", "--list", "/etc/crontabs");

        assertThat(out.rc()).as("<<F3 root-io keeps refusing mode 1730>> %s", out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("group/other-writable (mode 1730)");
    }

    // ---- canonical root ----------------------------------------------------------------------------------------------------

    @Test
    void root_withDoubleSlashesAndDotSegments_isTheSameRoot() throws Exception {
        fx.file("/etc/passwd", "x\n");
        var spelled = fx.root + "//./";

        assertThat(fx.call().root(spelled).run("canon").out()).isEqualTo(fx.root + "\n");
        assertThat(fx.call().root(spelled).run("read", "/etc//./passwd").out()).isEqualTo("x\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "//", "///", "/./", "/.//."})
    void seam_withTheRealRootSpelledAnyWay_isRefused(String spelling) throws Exception {
        var out = fx.call().root(spelling).run("canon");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("real root");
    }

    @ParameterizedTest
    @ValueSource(strings = {"relative/root", "../escape", "/a/../b"})
    void root_relativeOrWithDotDot_isRefused(String spelling) throws Exception {
        var out = fx.call().root(spelling.startsWith("/") ? fx.root + spelling : spelling).run("canon");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
    }

    @Test
    void path_withDotDotOrRelative_isRefused() throws Exception {
        assertThat(fx.call().run("read", "/etc/../etc/passwd").rc()).isEqualTo(REFUSE);
        assertThat(fx.call().run("read", "etc/passwd").rc()).isEqualTo(REFUSE);
    }

    // ---- write ---------------------------------------------------------------------------------------------------------------

    @Test
    void write_createsTheFileWithTheRequestedMode_leavesNoTemp() throws Exception {
        var out = fx.call().stdin("hello\n").run("write", "--mode", "600", "/etc/new");
        var file = fx.root.resolve("etc/new");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(file)).isEqualTo("hello\n");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
        try (var names = Files.list(fx.root.resolve("etc"))) {
            assertThat(names.map(p -> p.getFileName().toString()).toList()).containsExactly("new");
        }
    }

    @Test
    void write_defaultMode_is0644_andReplacesInPlaceByRename() throws Exception {
        fx.file("/etc/f", "old\n");

        var out = fx.call().stdin("new\n").run("write", "/etc/f");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(fx.root.resolve("etc/f"))).isEqualTo("new\n");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.root.resolve("etc/f")))).isEqualTo("rw-r--r--");
    }

    @Test
    void write_append_addsToTheEnd() throws Exception {
        fx.call().stdin("a\n").run("write", "--append", "/etc/ledger");
        var out = fx.call().stdin("b\n").run("write", "--append", "/etc/ledger");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(fx.root.resolve("etc/ledger"))).isEqualTo("a\nb\n");
    }

    @Test
    void write_throughASymlinkComponent_isRefused_nothingWritten() throws Exception {
        Files.createSymbolicLink(fx.root.resolve("etc/link"), fx.decoy);

        var out = fx.call().stdin("EVIL\n").run("write", "/etc/link/f");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.decoy.toFile().list()).isEmpty();
    }

    @Test
    void write_aComponentSwappedForASymlinkBetweenTwoSteps_isRefused_nothingWritten() throws Exception {
        fx.file("/etc/sub/keep", "k\n");

        var out = fx.call().swap("sub", fx.decoy).stdin("EVIL\n").run("write", "/etc/sub/f");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.decoy.toFile().list()).as("the decoy").isEmpty();
        assertThat(fx.root.resolve("etc/sub.swapped").toFile().list()).as("the swapped-aside original").containsExactly("keep");
    }

    @Test
    void write_overASymlinkLeaf_replacesTheLink_andNeverWritesThroughIt() throws Exception {
        var victim = Files.writeString(fx.decoy.resolve("victim"), "keep\n");

        Files.createSymbolicLink(fx.root.resolve("etc/l"), victim);
        var out = fx.call().stdin("new\n").run("write", "/etc/l");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(victim)).isEqualTo("keep\n");
        assertThat(Files.isSymbolicLink(fx.root.resolve("etc/l"))).isFalse();
        assertThat(fx.text(fx.root.resolve("etc/l"))).isEqualTo("new\n");
    }

    @Test
    void write_appendOverASymlinkLeaf_isRefused_neverFollowed() throws Exception {
        var victim = Files.writeString(fx.decoy.resolve("victim"), "keep\n");

        Files.createSymbolicLink(fx.root.resolve("etc/l"), victim);
        var out = fx.call().stdin("EVIL\n").run("write", "--append", "/etc/l");

        assertThat(out.rc()).as(out.err()).isIn(REFUSE, FAIL);
        assertThat(fx.text(victim)).isEqualTo("keep\n");
    }

    @Test
    void write_intoAGroupWritableDirectory_isRefused_nothingWritten() throws Exception {
        fx.file("/etc/loose/keep", "k");
        RootIoFixture.mode(fx.root.resolve("etc/loose"), "rwxrwxr-x");

        var out = fx.call().stdin("x").run("write", "/etc/loose/f");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.root.resolve("etc/loose").toFile().list()).containsExactly("keep");
    }

    @Test
    void write_notOwnedByTheTrustedUid_isRefused() throws Exception {
        var out = fx.call().seamUid(fx.uid + 1).stdin("x").run("write", "/etc/f");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.root.resolve("etc/f")).doesNotExist();
    }

    @Test
    void write_parentMissing_isFail_andCreatesNothing() throws Exception {
        var out = fx.call().stdin("x").run("write", "/no/such/f");

        assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
        assertThat(fx.root.resolve("no")).doesNotExist();
    }

    @Test
    void write_leafIsADirectory_isFail() throws Exception {
        var out = fx.call().stdin("x").run("write", "/etc");

        assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"664", "666", "757", "10000", "rw"})
    void aModeThatIsGroupOrOtherWritableOrNotOctal_isAUsageError_forWriteAndMkdir(String mode) throws Exception {
        assertThat(fx.call().stdin("x").run("write", "--mode", mode, "/etc/f").rc()).as("write " + mode).isEqualTo(USAGE);
        assertThat(fx.call().run("mkdir", "--mode", mode, "/etc/d").rc()).as("mkdir " + mode).isEqualTo(USAGE);
        assertThat(fx.root.resolve("etc/f")).doesNotExist();
        assertThat(fx.root.resolve("etc/d")).doesNotExist();
    }

    // ---- mkdir ---------------------------------------------------------------------------------------------------------------

    @Test
    void mkdirP_createsTheChain_withExactModeWhateverTheUmask_andIsIdempotent() throws Exception {
        var out = fx.call().run("mkdir", "-p", "--mode", "700", "/var/lib/x/y");
        var leaf = fx.root.resolve("var/lib/x/y");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(leaf))).isEqualTo("rwx------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(leaf.getParent()))).isEqualTo("rwxr-xr-x");
        assertThat(fx.call().run("mkdir", "-p", "--mode", "700", "/var/lib/x/y").rc()).isEqualTo(OK);
    }

    @Test
    void mkdir_withoutP_missingParent_isFail() throws Exception {
        var out = fx.call().run("mkdir", "/a/b");

        assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
        assertThat(fx.root.resolve("a")).doesNotExist();
    }

    @Test
    void mkdir_throughASymlinkComponent_isRefused_nothingCreated() throws Exception {
        Files.createSymbolicLink(fx.root.resolve("etc/link"), fx.decoy);

        var out = fx.call().run("mkdir", "-p", "/etc/link/new");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.decoy.toFile().list()).isEmpty();
    }

    @Test
    void mkdir_whereTheLeafIsASymlinkToADirectory_isRefused() throws Exception {
        Files.createSymbolicLink(fx.root.resolve("etc/link"), fx.decoy);

        var out = fx.call().run("mkdir", "-p", "/etc/link");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
    }

    @Test
    void mkdir_whereTheLeafIsAFile_isFail() throws Exception {
        fx.file("/etc/passwd", "x");

        assertThat(fx.call().run("mkdir", "-p", "/etc/passwd").rc()).isEqualTo(FAIL);
    }

    @Test
    void mkdir_aComponentSwappedForASymlinkBetweenTwoSteps_isRefused_nothingCreated() throws Exception {
        fx.file("/etc/sub/keep", "k\n");

        var out = fx.call().swap("sub", fx.decoy).run("mkdir", "-p", "/etc/sub/new/deeper");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.decoy.toFile().list()).isEmpty();
        assertThat(fx.root.resolve("etc/sub.swapped").toFile().list()).containsExactly("keep");
    }

    @Test
    void mkdir_underAGroupWritableParent_isRefused() throws Exception {
        RootIoFixture.mode(fx.root.resolve("etc"), "rwxrwxr-x");

        assertThat(fx.call().run("mkdir", "-p", "/etc/new").rc()).isEqualTo(REFUSE);
        assertThat(fx.root.resolve("etc/new")).doesNotExist();
    }

    // ---- 2. trust anchor -----------------------------------------------------------------------------------------------------

    @Test
    void rootIo_groupWritable_isRefused() throws Exception {
        fx.file("/etc/passwd", "x\n");
        RootIoFixture.mode(fx.rootIo, "rwxrwxr-x");

        var out = fx.call().run("read", "/etc/passwd");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
        assertThat(out.err()).contains("root-io").contains("writable");
    }

    @Test
    void rootIo_inAGroupWritableDirectory_isRefused() throws Exception {
        fx.file("/etc/passwd", "x\n");
        RootIoFixture.mode(fx.lib, "rwxrwxr-x");

        assertThat(fx.call().run("read", "/etc/passwd").rc()).isEqualTo(REFUSE);
    }

    @Test
    void trustedList_groupWritable_isRefused_missingIsRefused() throws Exception {
        fx.file("/etc/passwd", "x\n");
        var list = Files.writeString(fx.caller.getParent().resolve("v1-units"), "system x\n");

        RootIoFixture.mode(list, "rw-r--r--");
        assertThat(fx.call().trust(list).run("read", "/etc/passwd").rc()).isEqualTo(OK);
        RootIoFixture.mode(list, "rw-rw-r--");
        assertThat(fx.call().trust(list).run("read", "/etc/passwd").rc()).isEqualTo(REFUSE);
        assertThat(fx.call().trust(fx.caller.getParent().resolve("gone")).run("read", "/etc/passwd").rc()).isEqualTo(REFUSE);
    }

    @Test
    void rootIo_aShadowCopyFoundThroughPathInAWritableDirectory_isRefused_itsOwnChainIsJudged() throws Exception {
        fx.file("/etc/passwd", "x\n");
        var shadow = RootIoFixture.dir(fx.base.resolve("shadow"), "rwxrwxr-x").resolve("root-io");

        Files.copy(fx.rootIo, shadow);
        RootIoFixture.mode(shadow, "rwxr-xr-x");
        var out = fx.call().raw(fx.caller.toString(), "/usr/bin/env", "PATH=" + shadow.getParent() + ":" + fx.lib, "root-io", "--root", fx.root.toString(),
                                "--seam-anchor", fx.base.toString(), "--seam-uid", Integer.toString(fx.uid), "read", "/etc/passwd");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("root-io").contains("writable");
    }

    @Test
    void rootIo_invokedByARelativePath_isRefused() throws Exception {
        fx.file("/etc/passwd", "x\n");

        var out = fx.call().raw(fx.caller.toString(), "/bin/sh", "-c", "cd \"$1\" && shift && exec ./root-io \"$@\"", "sh", fx.lib.toString(), "--root",
                                fx.root.toString(), "--seam-anchor", fx.base.toString(), "--seam-uid", Integer.toString(fx.uid), "read", "/etc/passwd");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("must be invoked by an absolute path");
    }

    @Test
    void rootIo_invokedWithDotDotInItsPath_isRefused() throws Exception {
        fx.file("/etc/passwd", "x\n");
        var out = fx.call().exe(Path.of(fx.lib + "/../lib/root-io")).run("read", "/etc/passwd");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
    }

    @Test
    void withoutTheSeam_theChainFromTheRealRootIsJudged_andATempDirFailsIt() throws Exception {
        fx.file("/etc/passwd", "x\n");

        var out = fx.call().noSeam().run("read", "/etc/passwd");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("REFUSE");
    }

    @Test
    void seam_halfGiven_isAUsageError() throws Exception {
        var out = fx.call().noSeam().raw(fx.rootIo.toString(), "--root", fx.root.toString(), "--seam-uid", "1", "canon");

        assertThat(out.rc()).isEqualTo(USAGE);
    }

    @Test
    void seam_asUidZero_isRefused() throws Exception {
        var call = fx.call();

        if (fx.uid != 0) {
            call.prefix("/usr/bin/unshare", "-r");
        }
        var out = call.run("canon");

        Assumptions.assumeFalse(out.rc() != REFUSE && out.err().contains("unshare"), "SKIPPED: no user namespaces on this host (" + out.err().strip() + "); rehearsal-host check");
        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("uid 0");
    }

    /// Runs where `unshare -r` is refused (no user namespaces): the helper is started through a shim that makes os.geteuid() answer
    /// the given uid and then runs the helper's own file as __main__ with its own argv, so the uid-0 guard is judged on every host.
    private static final String GETEUID_SHIM = "import os,runpy,sys;u=int(sys.argv[1]);os.geteuid=lambda:u;sys.argv=sys.argv[2:];runpy.run_path(sys.argv[0],run_name='__main__')";

    @Test
    void seam_whenTheProcessUidIsZero_isRefused_onAnyHost() throws Exception {
        var control = fx.call().prefix("/usr/bin/python3", "-I", "-S", "-c", GETEUID_SHIM, "1000").run("canon");
        var out = fx.call().prefix("/usr/bin/python3", "-I", "-S", "-c", GETEUID_SHIM, "0").run("canon");

        assertThat(control.rc()).as("control: the shim alone must not break the helper: " + control.err()).isEqualTo(OK);
        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("uid 0");
    }

    @Test
    void usage_aCallerOption_unknownSubcommand_noSubcommand() throws Exception {
        assertThat(fx.call().raw(fx.caller.toString(), fx.rootIo.toString(), "--root", fx.root.toString(), "--caller", fx.caller.toString(), "canon").rc())
            .as("--caller is not an option: there is no caller to declare").isEqualTo(USAGE);
        assertThat(fx.call().run("frobnicate").rc()).as("unknown subcommand").isEqualTo(USAGE);
        assertThat(fx.call().run().rc()).as("no subcommand").isEqualTo(USAGE);
    }

    // ---- 3. host-command reads -----------------------------------------------------------------------------------------------

    private Path tool(String name, String body) throws IOException {
        return fx.tool(name, body);
    }

    @Test
    void hostRead_success_passesStdoutAndRc0() throws Exception {
        var getent = tool("getent", "echo 'root:x:0:0'");

        var out = fx.call().run("host-read", "--", getent.toString(), "passwd", "root");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).isEqualTo("root:x:0:0\n");
    }

    @Test
    void hostRead_getentRc2_isAbsent_andPrintsNothing() throws Exception {
        var getent = tool("getent", "echo junk; exit 2");

        var out = fx.call().run("host-read", "--", getent.toString(), "passwd", "nobody");

        assertThat(out.rc()).isEqualTo(ABSENT);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void hostRead_getentRc3_aLookupError_isUnreadable_neverAbsent() throws Exception {
        var getent = tool("getent", "echo 'enumeration not supported' >&2; exit 3");

        var out = fx.call().run("host-read", "--", getent.toString(), "passwd", "nobody");

        assertThat(out.rc()).isEqualTo(UNREADABLE);
        assertThat(out.err()).contains("UNREADABLE").contains("enumeration not supported");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4, 127, 255})
    void hostRead_anyOtherFailure_isUnreadable(int rc) throws Exception {
        var getent = tool("getent", "exit " + rc);

        assertThat(fx.call().run("host-read", "--", getent.toString(), "passwd", "x").rc()).isEqualTo(UNREADABLE);
    }

    @Test
    void hostRead_aToolKilledBySignal_isUnreadable() throws Exception {
        var getent = tool("getent", "kill -9 $$");

        assertThat(fx.call().run("host-read", "--", getent.toString(), "passwd", "x").rc()).isEqualTo(UNREADABLE);
    }

    @Test
    void hostRead_dpkgQuery_rc1IsAbsent_rc2IsUnreadable() throws Exception {
        var one = tool("dpkg-query", "exit 1");

        assertThat(fx.call().run("host-read", "--", one.toString(), "-W", "x").rc()).isEqualTo(ABSENT);
        tool("dpkg-query", "exit 2");
        assertThat(fx.call().run("host-read", "--", one.toString(), "-W", "x").rc()).isEqualTo(UNREADABLE);
    }

    @Test
    void hostRead_systemctlShow_hasNoAbsentCode_afailureIsUnreadable() throws Exception {
        var systemctl = tool("systemctl", "exit 1");

        assertThat(fx.call().run("host-read", "--", systemctl.toString(), "show", "u").rc()).isEqualTo(UNREADABLE);
    }

    @Test
    void hostRead_anUnlistedTool_hasNoAbsentCode() throws Exception {
        var foo = tool("foo", "exit 2");

        assertThat(fx.call().run("host-read", "--", foo.toString()).rc()).isEqualTo(UNREADABLE);
    }

    @Test
    void hostRead_absentCodeOnAListedTool_isAUsageError_oneMappingPerTool() throws Exception {
        var getent = tool("getent", "exit 3");

        assertThat(fx.call().run("host-read", "--absent", "3", "--", getent.toString()).rc()).isEqualTo(USAGE);
    }

    @Test
    void hostRead_aToolThatIsMissing_isUnreadable_neverAbsent() throws Exception {
        assertThat(fx.call().run("host-read", "--", fx.tools.resolve("getent").toString(), "passwd", "x").rc()).isEqualTo(UNREADABLE);
    }

    @Test
    void hostRead_aRelativeCommand_isAUsageError() throws Exception {
        assertThat(fx.call().run("host-read", "--", "getent", "passwd", "x").rc()).isEqualTo(USAGE);
    }

    @Test
    void hostRead_aGroupWritableTool_isRefused() throws Exception {
        var getent = tool("getent", "exit 0");

        RootIoFixture.mode(getent, "rwxrwxr-x");

        assertThat(fx.call().run("host-read", "--", getent.toString()).rc()).isEqualTo(REFUSE);
    }

    @Test
    void hostRead_theToolRunsWithAFixedEnvironment() throws Exception {
        var getent = tool("getent", "env");

        var out = fx.call().env("EVIL_VAR", "1").env("LD_PRELOAD", "/x").run("host-read", "--", getent.toString());

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).doesNotContain("EVIL_VAR").doesNotContain("LD_PRELOAD").contains("PATH=/usr/sbin:/usr/bin:/sbin:/bin").contains("LC_ALL=C");
    }

    @Test
    void python_plantedModulesOnPythonPath_areNotLoaded() throws Exception {
        var planted = RootIoFixture.dir(fx.base.resolve("planted"), "rwxr-xr-x");
        var marker = fx.base.resolve("marker");
        var getent = tool("getent", "echo ok");

        Files.writeString(planted.resolve("subprocess.py"), "open('" + marker + "', 'w').write('x')\n");
        var out = fx.call().env("PYTHONPATH", planted.toString()).run("host-read", "--", getent.toString());

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(marker).doesNotExist();
    }

    // ---- S2: install-from-commit ---------------------------------------------------------------------------------------------

    private static final String GIT = "/usr/bin/git";

    private Path repo;
    private String commit;

    @Test
    void everyFixtureRepoOfThisClassRunsNoBackgroundGit() throws Exception {
        repo = Files.createDirectories(tmp.resolve("quiet-src"));
        gitInitQuiet();
        for (var q : List.of(List.of("gc.auto", "0"), List.of("maintenance.auto", "false"), List.of("gc.autoDetach", "false"))) {
            assertThat(git("config", "--get", q.get(0))).as("<<RootIo fixture repo " + q.get(0) + ">>").isEqualTo(q.get(1));
        }
        // every repo of this class is made by gitInitQuiet: the one raw `init` call is the helper's own
        assertThat(Files.readString(Path.of("src/test/java/org/pragmatica/temper/v2/ops/rootio/RootIoTest.java")).split("git\\(\"init\"", -1).length - 1).isEqualTo(1);
    }

    /// #288: no background git (maintenance, gc --auto) may run in a fixture repo: it creates and deletes files under .git while a test walks the tree.
    private void gitInitQuiet() throws IOException, InterruptedException {
        git("init", "-q");
        git("config", "gc.auto", "0");
        git("config", "maintenance.auto", "false");
        git("config", "gc.autoDetach", "false");
    }

    private String git(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(GIT, "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "-C", repo.toString()));

        command.addAll(List.of(args));
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var outFile = Files.createTempFile(tmp, "git", ".out");

        builder.redirectErrorStream(true);
        builder.redirectOutput(outFile.toFile());
        var process = HermeticProcess.start(builder);

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        var text = Files.readString(outFile);

        assertThat(process.exitValue()).as(String.join(" ", args) + ": " + text).isZero();
        sealed(repo, repo.resolve(".git"), repo.resolve(".git/objects"));
        return text.strip();
    }

    /// The source walk (rule 1) refuses a group/other-writable directory, and git creates its directories with the host's umask (002 on
    /// some hosts): the fixture's source repo is made what a root-owned one is, not writable by group or other.
    private static void sealed(Path... dirs) throws IOException {
        for (var dir : dirs) {
            if (Files.isDirectory(dir)) {
                var perms = Files.getPosixFilePermissions(dir);

                perms.removeAll(List.of(PosixFilePermission.GROUP_WRITE, PosixFilePermission.OTHERS_WRITE));
                Files.setPosixFilePermissions(dir, perms);
            }
        }
    }

    private void repoWithTree() throws Exception {
        repo = Files.createDirectories(tmp.resolve("src"));
        gitInitQuiet();
        Files.writeString(repo.resolve("a.txt"), "one\n");
        Files.createDirectories(repo.resolve("bin"));
        Files.writeString(repo.resolve("bin/run.sh"), "#!/bin/sh\necho committed\n");
        repo.resolve("bin/run.sh").toFile().setExecutable(true);
        git("add", "-A");
        git("commit", "-q", "-m", "c1");
        commit = git("rev-parse", "HEAD");
    }

    private RootIoFixture.Out install(String... extra) throws Exception {
        var args = new ArrayList<>(List.of("install-from-commit", "--src", repo.toString(), "--commit", commit, "--dest", "/opt/ops"));

        args.addAll(List.of(extra));
        return fx.call().run(args.toArray(String[]::new));
    }

    private void opt() throws IOException {
        RootIoFixture.dir(fx.root.resolve("opt"), "rwxr-xr-x");
    }

    @Test
    void install_installsTheTreeOfTheCommit_notTheWorkingTree() throws Exception {
        repoWithTree();
        opt();
        Files.writeString(repo.resolve("a.txt"), "EDITED\n");
        Files.writeString(repo.resolve("untracked.txt"), "U\n");
        Files.delete(repo.resolve("bin/run.sh"));
        Files.createSymbolicLink(repo.resolve("bin/run.sh"), Path.of("/etc/passwd"));

        var out = install();
        var dest = fx.root.resolve("opt/ops");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(dest.resolve("a.txt"))).isEqualTo("one\n");
        assertThat(fx.text(dest.resolve("bin/run.sh"))).isEqualTo("#!/bin/sh\necho committed\n");
        assertThat(Files.isSymbolicLink(dest.resolve("bin/run.sh"))).isFalse();
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dest.resolve("bin/run.sh")))).isEqualTo("rwxr-xr-x");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dest.resolve("a.txt")))).isEqualTo("rw-r--r--");
        assertThat(dest.resolve("untracked.txt")).doesNotExist();
    }

    @Test
    void install_aSymlinkCommittedInTheTree_isRefused_andNothingAtAllIsInstalled() throws Exception {
        repoWithTree();
        opt();
        Files.createSymbolicLink(repo.resolve("link"), Path.of("/etc/passwd"));
        git("add", "-A");
        git("commit", "-q", "-m", "c2");
        commit = git("rev-parse", "HEAD");

        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("symlink");
        assertThat(fx.root.resolve("opt/ops")).as("validate every entry before the first write").doesNotExist();
    }

    @Test
    void install_aSubmoduleEntryInTheTree_isRefused() throws Exception {
        repoWithTree();
        opt();
        git("update-index", "--add", "--cacheinfo", "160000," + commit + ",sub");
        git("commit", "-q", "-m", "c2");
        commit = git("rev-parse", "HEAD");

        var out = install();

        assertThat(out.rc()).isEqualTo(REFUSE);
        assertThat(out.err()).as("a submodule has its own refusal").contains("submodule");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_subdir_installsOnlyThatSubtree_withThePrefixStripped() throws Exception {
        repoWithTree();
        opt();

        var out = install("--subdir", "bin");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.root.resolve("opt/ops/run.sh")).exists();
        assertThat(fx.root.resolve("opt/ops/a.txt")).doesNotExist();
    }

    @Test
    void install_isIdempotent() throws Exception {
        repoWithTree();
        opt();
        install();

        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(fx.root.resolve("opt/ops/a.txt"))).isEqualTo("one\n");
    }

    @Test
    void install_aCommitThatIsNotThere_isRefused() throws Exception {
        repoWithTree();
        opt();
        commit = "0".repeat(40);

        var out = install();

        assertThat(out.rc()).isEqualTo(REFUSE);
        assertThat(out.err()).as("a missing object says so").contains("is not in the source");
    }

    @ParameterizedTest
    @ValueSource(strings = {"HEAD", "main", "abc1234", "ABCDEF0123456789ABCDEF0123456789ABCDEF01"})
    void install_aCommitThatIsNotAFullLowercaseSha_isAUsageError(String ref) throws Exception {
        repoWithTree();
        opt();
        commit = ref;

        assertThat(install().rc()).isEqualTo(USAGE);
    }

    @Test
    void install_aSourceThatIsNotARepository_isRefused() throws Exception {
        repoWithTree();
        opt();
        repo = Files.createDirectories(tmp.resolve("plain"));
        sealed(repo);

        assertThat(install().rc()).isEqualTo(REFUSE);
    }

    @Test
    void install_inheritedGitEnvironment_isIgnored() throws Exception {
        repoWithTree();
        opt();
        var other = Files.createDirectories(tmp.resolve("other"));
        var saved = repo;

        repo = other;
        gitInitQuiet();
        repo = saved;
        var out = fx.call().env("GIT_DIR", other.resolve(".git").toString()).env("GIT_OBJECT_DIRECTORY", other.resolve(".git/objects").toString())
                    .run("install-from-commit", "--src", repo.toString(), "--commit", commit, "--dest", "/opt/ops");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(fx.root.resolve("opt/ops/a.txt"))).isEqualTo("one\n");
    }

    @Test
    void install_aReplaceRefInTheSource_cannotSubstituteTheCommittedBytes() throws Exception {
        repoWithTree();
        opt();
        var blob = git("rev-parse", commit + ":a.txt");
        Files.writeString(repo.resolve("evil.tmp"), "EVIL\n");
        var evil = git("hash-object", "-w", "evil.tmp");

        git("replace", blob, evil);
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(fx.root.resolve("opt/ops/a.txt"))).isEqualTo("one\n");
    }

    @Test
    void install_destThroughASymlink_isRefused_nothingWritten() throws Exception {
        repoWithTree();
        Files.createSymbolicLink(fx.root.resolve("opt"), fx.decoy);

        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.decoy.toFile().list()).isEmpty();
    }

    @Test
    void install_destParentSwappedForASymlinkBetweenTwoSteps_isRefused_nothingWritten() throws Exception {
        repoWithTree();
        opt();

        var out = fx.call().swap("opt", fx.decoy).run("install-from-commit", "--src", repo.toString(), "--commit", commit, "--dest", "/opt/ops");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.decoy.toFile().list()).isEmpty();
    }

    @Test
    void install_destGroupWritable_isRefused() throws Exception {
        repoWithTree();
        opt();
        RootIoFixture.mode(fx.root.resolve("opt"), "rwxrwxr-x");

        assertThat(install().rc()).isEqualTo(REFUSE);
    }

    // ---- fix round 1, items 1-2: install proves the bytes from the sha down; dest is exactly the tree -----------------------------

    private static final String GIT_CONSTANT = "GIT = \"/usr/bin/git\"";

    /// The filter the lying git pipes its answers through: every tree object in a `cat-file --batch` stream is rewritten by `lie`
    /// (swapped: a.txt's blob id replaced; extra: one more entry; missing: a.txt dropped; modeDropped / modeAdded: the x bit flipped;
    /// truth: unchanged). The header still names the real object id, so only a hash computed by the reader can tell.
    private static final String TREE_LIAR = """
        import sys
        lie, blob = sys.argv[1], bytes.fromhex(sys.argv[2])
        def entries(body):
            out, pos = [], 0
            while pos < len(body):
                sp = body.index(b" ", pos); nul = body.index(b"\\0", sp)
                out.append([body[pos:sp], body[sp + 1:nul], body[nul + 1:nul + 21]]); pos = nul + 21
            return out
        def lying(body):
            es = entries(body)
            if lie == "swapped":
                es = [[m, n, blob if n == b"a.txt" else h] for m, n, h in es]
            elif lie == "extra":
                es.append([b"100644", b"extra.sh", blob])
            elif lie == "missing":
                es = [e for e in es if e[1] != b"a.txt"]
            elif lie == "modeDropped":
                es = [[b"100644" if m == b"100755" else m, n, h] for m, n, h in es]
            elif lie == "modeAdded":
                es = [[b"100755" if m == b"100644" else m, n, h] for m, n, h in es]
            return b"".join(m + b" " + n + b"\\0" + h for m, n, h in es)
        data = sys.stdin.buffer.read(); out = b""; pos = 0
        while pos < len(data):
            nl = data.index(b"\\n", pos); head = data[pos:nl].split()
            if len(head) != 3:
                out += data[pos:nl + 1]; pos = nl + 1; continue
            size = int(head[2]); body = data[nl + 1:nl + 1 + size]; pos = nl + 2 + size
            if head[1] == b"tree":
                body = lying(body)
            out += b"%s %s %d\\n" % (head[0], head[1], len(body)) + body + b"\\n"
        sys.stdout.buffer.write(out)
        """;

    /// root-io's copy in the fixture with `GIT` pointing at a wrapper that runs the real git and rewrites the tree objects it answers
    /// with `lie`: a git whose tree answer is not the commit's tree. Every blob and the commit stay genuine, so only root-io's own
    /// hashes from the sha down can tell. The seam skips the chain check of GIT.
    private void gitThatLiesAboutTrees(String lie, String blob) throws IOException {
        var filter = fx.tools.resolve("tree-liar.py");

        Files.writeString(filter, TREE_LIAR);
        useGit(fx.tool("lying-git", "/usr/bin/git \"$@\" | " + PYTHON + " " + filter + " " + lie + " " + blob));
    }

    /// root-io's copy in the fixture with `GIT` pointing at `wrapper`.
    private void useGit(Path wrapper) throws IOException {
        var original = Files.readString(fx.rootIo);
        var patched = original.replace(GIT_CONSTANT, "GIT = \"" + wrapper + "\"");

        assertThat(patched).as("root-io still names its git as " + GIT_CONSTANT + " (the wrapper could not be put in its place)").isNotEqualTo(original);
        Files.writeString(fx.rootIo, patched);
    }

    private String commitChange(String file, String content, String message) throws Exception {
        Files.writeString(repo.resolve(file), content);
        git("add", "-A");
        git("commit", "-q", "-m", message);
        return git("rev-parse", "HEAD");
    }

    @Test
    void install_throughAGitThatTellsTheTruth_stillInstalls_soTheWrapperIsNotTheCauseOfTheRefusalsBelow() throws Exception {
        repoWithTree();
        opt();
        gitThatLiesAboutTrees("truth", "00".repeat(20));

        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(fx.root.resolve("opt/ops/a.txt"))).isEqualTo("one\n");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"swapped", "extra", "missing", "modeDropped", "modeAdded"})
    void install_aGitThatAnswersAnotherTreeThanTheCommits_isRefused_nothingIsInstalled(String lie) throws Exception {
        repoWithTree();
        opt();
        commitChange("a.txt", "two\n", "c2");
        var other = git("rev-parse", "HEAD:a.txt");

        gitThatLiesAboutTrees(lie, other);
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.root.resolve("opt/ops")).as("nothing is written for a tree root-io could not prove").doesNotExist();
    }

    @Test
    void install_aTreeObjectReplacedUnderTheCommit_isRefused_nothingIsInstalled() throws Exception {
        repoWithTree();
        opt();
        var other = commitChange("a.txt", "two\n", "c2");
        var pinned = git("rev-parse", commit + "^{tree}");
        var forged = git("rev-parse", other + "^{tree}");
        var objects = repo.resolve(".git/objects");

        Files.copy(objects.resolve(forged.substring(0, 2)).resolve(forged.substring(2)), objects.resolve(pinned.substring(0, 2)).resolve(pinned.substring(2)),
                   java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"uploadpack", "sshCommand", "ext"})
    void install_aPromisorRemoteInTheSource_runsNoCommand_whenABlobIsMissing(String executor) throws Exception {
        repoWithTree();
        opt();
        var marker = fx.base.resolve("fired");
        var blob = git("rev-parse", commit + ":a.txt");

        git("config", "core.repositoryformatversion", "1");
        git("config", "extensions.partialClone", "origin");
        git("config", "remote.origin.promisor", "true");
        if (executor.equals("uploadpack")) {
            git("config", "remote.origin.url", "file://" + tmp.resolve("nowhere.git"));
            git("config", "remote.origin.uploadpack", "touch " + marker + "; git-upload-pack");
        } else if (executor.equals("ext")) {
            git("config", "protocol.ext.allow", "always");
            git("config", "remote.origin.url", "ext::touch " + marker);
        } else {
            git("config", "remote.origin.url", "ssh://nohost.invalid/r.git");
            git("config", "core.sshCommand", fx.tool("ssh-marker", "touch " + marker + "\nexit 1").toString());
        }
        Files.delete(repo.resolve(".git/objects").resolve(blob.substring(0, 2)).resolve(blob.substring(2)));
        var out = install();

        assertThat(marker).as("a command named by the source repo's config ran (root-io's git fetched a missing blob)").doesNotExist();
        assertThat(out.rc()).as("a missing blob is never an installed file: " + out.err()).isNotEqualTo(OK);
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    /// A loose object `id` of `type` holding `body` in the object store `objects` (the id is NOT checked against the body: a forgery is possible).
    private static void looseObject(Path objects, String id, String type, byte[] body) throws IOException {
        var raw = new java.io.ByteArrayOutputStream();

        raw.writeBytes((type + " " + body.length + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        raw.writeBytes(body);
        var packed = new java.io.ByteArrayOutputStream();

        try (var deflater = new java.util.zip.DeflaterOutputStream(packed)) {
            deflater.write(raw.toByteArray());
        }
        var file = objects.resolve(id.substring(0, 2)).resolve(id.substring(2));

        Files.createDirectories(file.getParent());
        Files.write(file, packed.toByteArray());
    }

    /// The source's own loose object of a.txt's blob is replaced by one holding `held` under the same id: a forgery when `held` differs.
    private String replaceTheBlobOfATxtInTheSource(byte[] held) throws Exception {
        var blob = git("rev-parse", commit + ":a.txt");
        var objects = repo.resolve(".git/objects");

        Files.delete(objects.resolve(blob.substring(0, 2)).resolve(blob.substring(2)));
        looseObject(objects, blob, "blob", held);
        return blob;
    }

    @Test
    void install_aBlobThatIsInTheSourceItself_isInstalled_soTheStoreIsReallyRead() throws Exception {
        repoWithTree();
        opt();
        replaceTheBlobOfATxtInTheSource("one\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(fx.root.resolve("opt/ops/a.txt"))).isEqualTo("one\n");
    }

    @Test
    void install_aForgedBlobInTheSource_isRefused_nothingIsInstalled() throws Exception {
        repoWithTree();
        opt();
        replaceTheBlobOfATxtInTheSource("forged\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("does not hash to its id");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_aGitThatDoesNotAnswerInTime_isRefused_nothingIsInstalled_theBoundIsTheOneOfHostReads() throws Exception {
        repoWithTree();
        opt();
        var blob = git("rev-parse", commit + ":a.txt");
        var object = repo.resolve(".git/objects").resolve(blob.substring(0, 2)).resolve(blob.substring(2));

        Files.delete(object);
        var made = HermeticProcess.start(HermeticProcess.cleared(HermeticProcess.builder(List.of("/usr/bin/mkfifo", object.toString())))).waitFor();
        var original = Files.readString(fx.rootIo);
        var patched = original.replace("TOOL_TIMEOUT = 120", "TOOL_TIMEOUT = 3");

        assertThat(made).as("mkfifo").isZero();
        assertThat(patched).as("root-io names one bound for every tool it runs: TOOL_TIMEOUT = 120").isNotEqualTo(original);
        Files.writeString(fx.rootIo, patched);
        var out = fx.call().softLimit(30).run("install-from-commit", "--src", repo.toString(), "--commit", commit, "--dest", "/opt/ops");

        assertThat(out.rc()).as("root-io must give up on its git by itself within the bound: " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("did not answer");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    /// The source repo's config and hooks all name one marker command, so any execution of them by git shows as `marker`.
    private Path liveMarkers() throws Exception {
        var marker = fx.base.resolve("fired");
        var touch = fx.tool("touch-marker", "touch " + marker);
        var hooks = RootIoFixture.dir(tmp.resolve("hooks"), "rwxr-xr-x");

        for (var hook : List.of("post-checkout", "post-index-change", "reference-transaction", "post-merge", "pre-auto-gc")) {
            Files.copy(touch, hooks.resolve(hook));
            RootIoFixture.mode(hooks.resolve(hook), "rwxr-xr-x");
        }
        git("config", "core.hooksPath", hooks.toString());
        git("config", "core.fsmonitor", touch.toString());
        git("config", "core.pager", touch.toString());
        git("config", "gc.auto", "1");
        return marker;
    }

    @Test
    void install_aSourceWithFsmonitorHooksAndPagerInItsConfig_runsNoneOfThem() throws Exception {
        repoWithTree();
        opt();
        var marker = liveMarkers();

        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(marker).as("a command named by the source repo's config or hooks ran").doesNotExist();
    }

    /// Validates the instrument of the test above: the same markers DO fire when git runs a working-tree verb in the source repo, so a
    /// root-io that did that (status, checkout, diff, archive of the worktree) would turn the test above red. Today's verbs
    /// (cat-file --batch over alternate objects) trigger none of fsmonitor, hooks and pager.
    @Test
    void theFsmonitorProbe_goesRed_whenGitRunsAWorkingTreeVerbInTheSource() throws Exception {
        repoWithTree();
        opt();
        var marker = liveMarkers();

        useGit(fx.tool("status-git", "/usr/bin/git -C " + repo + " status >/dev/null 2>&1; exec /usr/bin/git \"$@\""));
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(marker).as("the markers are live: a working-tree verb in the source runs them").exists();
    }

    private Path dest() {
        return fx.root.resolve("opt/ops");
    }

    @Test
    void install_aFileInDestThatIsNotInTheTree_isGoneAfterwards_orTheInstallIsRefused() throws Exception {
        repoWithTree();
        opt();
        install();
        var outside = RootIoFixture.dir(tmp.resolve("outside"), "rwxr-xr-x");

        Files.writeString(outside.resolve("keep"), "k");
        Files.writeString(dest().resolve("stale"), "s");
        Files.writeString(dest().resolve("bin/old.sh"), "#!/bin/sh\n");
        Files.createDirectories(dest().resolve("gone/deeper"));
        Files.writeString(dest().resolve("gone/deeper/x"), "x");
        Files.createSymbolicLink(dest().resolve("link"), outside);

        var out = install();

        if (out.rc() == OK) {
            assertThat(dest().resolve("stale")).doesNotExist();
            assertThat(dest().resolve("bin/old.sh")).doesNotExist();
            assertThat(dest().resolve("gone/deeper/x")).doesNotExist();
            assertThat(Files.exists(dest().resolve("link"), java.nio.file.LinkOption.NOFOLLOW_LINKS)).as("a stale symlink is removed, never followed").isFalse();
            assertThat(fx.text(dest().resolve("a.txt"))).isEqualTo("one\n");
        } else {
            assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        }
        assertThat(outside.resolve("keep")).as("removal never follows a link out of dest").exists();
    }

    @Test
    void install_aScriptDeletedByALaterCommit_isNotLeftInstalledAndExecutable() throws Exception {
        repoWithTree();
        opt();
        install();
        git("rm", "-q", "bin/run.sh");
        git("commit", "-q", "-m", "drop run.sh");
        commit = git("rev-parse", "HEAD");

        var out = install();

        if (out.rc() == OK) {
            assertThat(dest().resolve("bin/run.sh")).as("the old script must not survive the new tree").doesNotExist();
            assertThat(fx.text(dest().resolve("a.txt"))).isEqualTo("one\n");
        } else {
            assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        }
    }

    // ---- fix round 1, item 1 (continued): what root-io accepts in a tree it proved, how git is run, what it leaves behind --------------------------

    /// `git args` with `stdin` as its input, in the source repo; the output, stripped.
    private String gitWithInput(byte[] stdin, String... args) throws Exception {
        var input = Files.createTempFile(tmp, "git", ".in");

        Files.write(input, stdin);
        var command = new ArrayList<String>(List.of(GIT, "-C", repo.toString()));

        command.addAll(List.of(args));
        var output = Files.createTempFile(tmp, "git", ".out");
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));

        builder.redirectErrorStream(true);
        builder.redirectInput(input.toFile());
        builder.redirectOutput(output.toFile());
        var process = HermeticProcess.start(builder);

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(String.join(" ", args) + ": " + Files.readString(output)).isZero();
        return Files.readString(output).strip();
    }

    private static byte[] treeBody(String... modeNameIdTriples) {
        var body = new java.io.ByteArrayOutputStream();

        for (int i = 0; i < modeNameIdTriples.length; i += 3) {
            body.writeBytes((modeNameIdTriples[i] + " " + modeNameIdTriples[i + 1] + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            body.writeBytes(java.util.HexFormat.of().parseHex(modeNameIdTriples[i + 2]));
        }
        return body.toByteArray();
    }

    /// Writes a tree object with exactly `body` (git is told not to check it) and a commit over it; `commit` becomes that commit.
    private void commitOverRawTree(byte[] body) throws Exception {
        var tree = gitWithInput(body, "hash-object", "-w", "-t", "tree", "--literally", "--stdin");
        var raw = ("tree " + tree + "\nauthor t <t@t> 1 +0000\ncommitter t <t@t> 1 +0000\n\nraw\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);

        commit = gitWithInput(raw, "hash-object", "-w", "-t", "commit", "--literally", "--stdin");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"dotdotName, 100644, '..'", "dotName, 100644, '.'", "dotGitName, 100644, .git", "slashInName, 100644, 'a/b'", "emptyName, 100644, ''",
                "unsupportedMode, 100664, x.txt", "symlinkMode, 120000, x.txt", "submoduleMode, 160000, x.txt"})
    void install_aTreeEntryThatIsUnsafeOrNotAPlainFile_isRefused_nothingIsInstalled(String row, String mode, String name) throws Exception {
        repoWithTree();
        opt();
        var blob = git("rev-parse", commit + ":a.txt");

        commitOverRawTree(treeBody(mode, name, blob));
        var out = install();

        assertThat(out.rc()).as(row + ": " + out.err()).isEqualTo(REFUSE);
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_aTreeWithTwoEntriesOfOneName_isRefused_nothingIsInstalled() throws Exception {
        repoWithTree();
        opt();
        var blob = git("rev-parse", commit + ":a.txt");

        commitOverRawTree(treeBody("100644", "a.txt", blob, "100644", "a.txt", blob));
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_aFileEntryThatNamesATreeObject_andADirectoryEntryThatNamesABlob_areRefused() throws Exception {
        repoWithTree();
        opt();
        var blob = git("rev-parse", commit + ":a.txt");
        var tree = git("rev-parse", commit + ":bin");

        commitOverRawTree(treeBody("100644", "x.txt", tree));
        assertThat(install().rc()).as("a file entry naming a tree object").isEqualTo(REFUSE);
        commitOverRawTree(treeBody("40000", "x", blob));
        assertThat(install().rc()).as("a directory entry naming a blob").isEqualTo(REFUSE);
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_aBlobIdGivenAsTheCommit_isRefused_evenWhenItsTextLooksLikeACommit() throws Exception {
        repoWithTree();
        opt();
        var tree = git("rev-parse", commit + "^{tree}");

        commit = gitWithInput(("tree " + tree + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8), "hash-object", "-w", "--stdin");
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @ParameterizedTest(name = "--subdir {0}")
    @ValueSource(strings = {"a.txt", "nope", "bin/nope"})
    void install_aSubdirThatIsAFileOrIsNotThere_isRefused_nothingIsInstalled(String subdir) throws Exception {
        repoWithTree();
        opt();

        var out = install("--subdir", subdir);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("a file or a missing name is no subdirectory").contains("no files under");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_runsGitOverAFreshGitDirWithNoConfig_theSourceOnlyAsAlternates_andLeavesNothingBehind() throws Exception {
        repoWithTree();
        opt();
        var record = fx.base.resolve("git-record");

        useGit(fx.tool("recording-git", "for a in \"$@\"; do case \"$a\" in --git-dir=*) D=${a#--git-dir=};; esac; done\n"
                                         + "{ echo \"DIR=$D\"; echo \"CWD=$(pwd)\"; echo \"LS=$(ls -A \"$D\" | tr '\\n' ' ')\"; echo \"PATH=$PATH\"; env | grep '^GIT_' | sort; } >> " + record
                                         + "\nexec /usr/bin/git \"$@\""));
        var out = install();
        var lines = Files.readAllLines(record);
        var dir = lines.stream().filter(l -> l.startsWith("DIR=")).findFirst().orElseThrow().substring(4);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(dir).as("a fresh directory, not the source").doesNotStartWith(repo.toString()).contains("root-io-");
        assertThat(lines).as("no config in it (only HEAD, objects, refs), cwd is it").contains("LS=HEAD objects refs ", "CWD=" + dir);
        assertThat(lines).contains("GIT_NO_LAZY_FETCH=1", "GIT_CONFIG_NOSYSTEM=1", "GIT_CONFIG_GLOBAL=/dev/null",
                                  "GIT_ALTERNATE_OBJECT_DIRECTORIES=" + repo.resolve(".git/objects"));
        assertThat(lines).as("replace refs, prompts and optional locks are off; PATH is the fixed two directories").contains("GIT_NO_REPLACE_OBJECTS=1",
                                                                                                                                "GIT_TERMINAL_PROMPT=0",
                                                                                                                                "GIT_OPTIONAL_LOCKS=0",
                                                                                                                                "PATH=/usr/bin:/bin");
        assertThat(Path.of(dir)).as("the scratch git-dir is removed afterwards").doesNotExist();
    }

    @Test
    void install_aRefusedInstall_alsoRemovesItsScratchGitDir() throws Exception {
        repoWithTree();
        opt();
        var record = fx.base.resolve("git-record");

        useGit(fx.tool("recording-git", "for a in \"$@\"; do case \"$a\" in --git-dir=*) D=${a#--git-dir=};; esac; done\necho \"DIR=$D\" >> " + record
                                         + "\nexec /usr/bin/git \"$@\""));
        commit = "0".repeat(40);
        var out = install();
        var dir = Files.readAllLines(record).get(0).substring(4);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(Path.of(dir)).doesNotExist();
    }

    @Test
    void hostRead_withoutTheDoubleDash_isAUsageError() throws Exception {
        var getent = tool("getent", "exit 0");

        assertThat(fx.call().run("host-read", getent.toString(), "passwd", "x").rc()).isEqualTo(USAGE);
    }

    // ---- fix round 1, items 3-5: isolation enforced, caller derived, one absent-code table ------------------------------------------

    private static final String PYTHON = "/usr/bin/python3";

    @ParameterizedTest(name = "python3 {0}")
    @ValueSource(strings = {"", "-I", "-S"})
    void python_withoutBothIsolationFlags_isRefused(String flags) throws Exception {
        var prefix = new ArrayList<>(List.of(PYTHON));

        if (!flags.isEmpty()) {
            prefix.add(flags);
        }
        var out = fx.call().prefix(prefix.toArray(String[]::new)).run("canon");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.out()).isEmpty();
    }

    @Test
    void python_withBothIsolationFlags_runs() throws Exception {
        var out = fx.call().prefix(PYTHON, "-I", "-S").run("canon");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
    }

    @Test
    void python_withoutTheFlags_importsNothingFromPythonPathBeforeRefusing() throws Exception {
        var planted = RootIoFixture.dir(fx.base.resolve("planted"), "rwxr-xr-x");
        var marker = fx.base.resolve("marker");

        Files.writeString(planted.resolve("re.py"), "open('" + marker + "', 'w').write('x')\n");
        var out = fx.call().prefix(PYTHON).env("PYTHONPATH", planted.toString()).run("canon");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(marker).as("root-io imported a module of the caller's PYTHONPATH before it checked its own flags").doesNotExist();
    }

    @ParameterizedTest(name = "{0} --absent {1}, tool exits {2}")
    @CsvSource({"getent, 2, 2", "getent, 3, 3", "dpkg-query, 1, 1", "systemctl, 3, 3", "foo, 2, 2", "foo, '2,5', 5"})
    void hostRead_theAbsentFlag_isNeverHonoured_theTableInsideRootIoIsTheOnlyMapping(String name, String codes, int exit) throws Exception {
        var tool = tool(name, "exit " + exit);

        var out = fx.call().run("host-read", "--absent", codes, "--", tool.toString(), "x");

        assertThat(out.rc()).as(out.err()).isIn(USAGE, UNREADABLE);
    }

    @Test
    void hostRead_systemctlIsActive_rc3IsAbsent_butSystemctlShow_rc3IsUnreadable_theTableIsKeyedByToolAndSubcommand() throws Exception {
        var systemctl = tool("systemctl", "exit 3");

        assertThat(fx.call().run("host-read", "--", systemctl.toString(), "is-active", "u").rc()).as("is-active: 3 is its documented not-active answer").isEqualTo(ABSENT);
        assertThat(fx.call().run("host-read", "--", systemctl.toString(), "show", "u").rc()).as("show has no absent code").isEqualTo(UNREADABLE);
    }

    @Test
    void hostRead_systemctlIsActive_rc4NoSuchUnitIsAbsent_cSwitchR2() throws Exception {
        var noSuchUnit = tool("systemctl", "echo inactive; exit 4");

        assertThat(fx.call().run("host-read", "--", noSuchUnit.toString(), "is-active", "--user", "-M", "temper@", "temper-agent").rc())
            .as("is-active: 4 is systemctl(1)'s documented 'no such unit' (a unit not installed yet)").isEqualTo(ABSENT);
        assertThat(fx.call().run("host-read", "--", noSuchUnit.toString(), "show", "u").rc()).as("show has no absent code: 4 there is UNREADABLE").isEqualTo(UNREADABLE);
    }

    /// a separate test (its own fixture): the fake tool is one file per name, so a second body would overwrite the first before its assertion ran
    @Test
    void hostRead_systemctlIsActive_rc1AndRc5StayUnreadable_cSwitchR2() throws Exception {
        var failed = tool("systemctl", "exit 1");

        assertThat(fx.call().run("host-read", "--", failed.toString(), "is-active", "u").rc()).as("1 is not a documented is-active absent code").isEqualTo(UNREADABLE);

        var other = tool("systemctl", "exit 5");

        assertThat(fx.call().run("host-read", "--", other.toString(), "is-active", "u").rc()).as("5 is not a documented is-active absent code").isEqualTo(UNREADABLE);
    }

    // ---- fix round 1, item 7: tests for the mutant survivors (each names the line it pins) ----------------------------------------------------

    private static String perms(Path path) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
    }

    private Path scriptInCutover(String name, String body) throws IOException {
        var script = fx.caller.getParent().resolve(name);

        Files.writeString(script, body);
        RootIoFixture.mode(script, "rwxr-xr-x");
        return script;
    }

    @Test
    void seam_aUidThatIsNoInteger_isAUsageError() throws Exception {
        var out = fx.call().raw(fx.rootIo.toString(), "--root", fx.root.toString(), "--seam-anchor", fx.base.toString(), "--seam-uid", "root", "canon");

        assertThat(out.rc()).as(out.err()).isEqualTo(USAGE);
    }

    @Test
    void seam_aSwapWithoutTheSeam_isAUsageError() throws Exception {
        var out = fx.call().noSeam().raw(fx.rootIo.toString(), "--root", fx.root.toString(), "--seam-swap", "etc=" + fx.decoy, "canon");

        assertThat(out.rc()).as(out.err()).isEqualTo(USAGE);
    }

    @Test
    void seam_aSwapWithoutAnEqualsSign_isAUsageError() throws Exception {
        var out = fx.call().raw(fx.rootIo.toString(), "--root", fx.root.toString(), "--seam-anchor", fx.base.toString(), "--seam-uid", Integer.toString(fx.uid),
                                "--seam-swap", "etc", "canon");

        assertThat(out.rc()).as(out.err()).isEqualTo(USAGE);
    }

    @Test
    void seam_aRootOutsideTheAnchor_isRefused() throws Exception {
        var out = fx.call().raw(fx.caller.toString(), fx.rootIo.toString(), "--root", fx.decoy.toString(), "--seam-anchor", fx.root.toString(), "--seam-uid",
                                Integer.toString(fx.uid), "canon");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("not under the seam anchor");
    }

    @Test
    void write_appendCreatingAFile_withoutAMode_leavesItOwnerOnly_theUmaskIsRootIosOwnWhateverTheCallerHas() throws Exception {
        var umask0 = scriptInCutover("umask0", "#!/bin/sh\numask 0\n\"$@\"\nexit $?\n");

        var out = fx.call().caller(umask0).stdin("x").run("write", "--append", "/etc/fresh");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(perms(fx.root.resolve("etc/fresh"))).isEqualTo("rw-------");
    }

    @Test
    void write_appendWithAMode_setsThatModeOnAnExistingFile() throws Exception {
        var ledger = fx.file("/etc/ledger", "a\n");

        var out = fx.call().stdin("b\n").run("write", "--append", "--mode", "600", "/etc/ledger");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(perms(ledger)).isEqualTo("rw-------");
        assertThat(fx.text(ledger)).isEqualTo("a\nb\n");
    }

    @Test
    void mkdir_ofAnExistingDirectory_setsTheRequestedMode() throws Exception {
        var existing = RootIoFixture.dir(fx.root.resolve("etc/d"), "rwxr-xr-x");

        var out = fx.call().run("mkdir", "--mode", "700", "/etc/d");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(perms(existing)).isEqualTo("rwx------");
    }

    private Path fifo(String name) throws Exception {
        return mkfifo(fx.root.resolve("etc").resolve(name));
    }

    private Path mkfifo(Path path) throws Exception {
        var process = HermeticProcess.start(HermeticProcess.cleared(HermeticProcess.builder(List.of("/usr/bin/mkfifo", path.toString()))));

        assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
        RootIoFixture.mode(path, "rw-r--r--");
        return path;
    }

    @Test
    void read_aFifoAtTheLeaf_isRefused_andNeverBlocks() throws Exception {
        fifo("pipe");

        var out = fx.call().softLimit(10).run("read", "/etc/pipe");

        assertThat(out.rc()).as("a blocking open waits for a writer for ever: " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("not a regular file");
    }

    @Test
    void write_appendToAFifo_isRefused_nothingIsWritten() throws Exception {
        var fifo = fifo("pipe");
        var holder = HermeticProcess.start(HermeticProcess.cleared(HermeticProcess.builder(List.of("/bin/sh", "-c", "exec 3<>\"$0\"; echo ready; exec sleep 60", fifo.toString()))));

        try {
            assertThat(holder.inputReader().readLine()).as("a reader holds the fifo open").isEqualTo("ready");
            var out = fx.call().softLimit(10).stdin("x").run("write", "--append", "/etc/pipe");

            assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
            assertThat(out.err()).contains("not a regular file");
        } finally {
            holder.destroyForcibly();
        }
    }

    @Test
    void install_aGitThatFailsWithAMessage_isRefusedWithThatMessage_nothingIsInstalled() throws Exception {
        repoWithTree();
        opt();
        useGit(fx.tool("failing-git", "echo 'fatal: boom' >&2\nexit 3"));

        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("cannot read the objects").contains("fatal: boom");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {"theIdIsNotTheAskedOne|s/^[0-9a-f]\\{40\\} /0000000000000000000000000000000000000000 /",
                                         "theSizeIsNoNumber|s/^\\([0-9a-f]\\{40\\} [a-z]* \\)\\([0-9]*\\)$/\\1x\\2/",
                                         "aFourthField|s/^\\([0-9a-f]\\{40\\} [a-z]* [0-9]*\\)$/\\1 extra/"})
    void install_aGitHeaderThatIsNotExactlyIdTypeSize_isRefused_nothingIsInstalled(String row, String sed) throws Exception {
        repoWithTree();
        opt();
        useGit(fx.tool("lying-header-git", "/usr/bin/git \"$@\" | /usr/bin/sed -e '" + sed + "'"));

        var out = install();

        assertThat(out.rc()).as(row + ": " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("git answered");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_aSourcePathWithAColon_isRefused_itWouldSplitTheAlternatesList() throws Exception {
        repoWithTree();
        opt();
        var src = tmp.resolve("decoy-dir") + ":" + repo.resolve(".git");

        var out = fx.call().run("install-from-commit", "--src", src, "--commit", commit, "--dest", "/opt/ops");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("cannot be handed to git");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_fromABareSource_installsTheCommit() throws Exception {
        repoWithTree();
        opt();
        var bare = tmp.resolve("bare.git");

        git("clone", "-q", "--bare", repo.toString(), bare.toString());
        sealed(bare, bare.resolve("objects"));
        var out = fx.call().run("install-from-commit", "--src", bare.toString(), "--commit", commit, "--dest", "/opt/ops");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(fx.root.resolve("opt/ops/a.txt"))).isEqualTo("one\n");
    }

    @Test
    void install_aTreeWhoseLastEntryIsCutShort_isRefusedAsMalformed_nothingIsInstalled() throws Exception {
        repoWithTree();
        opt();
        var whole = treeBody("100644", "a.txt", git("rev-parse", commit + ":a.txt"));

        commitOverRawTree(java.util.Arrays.copyOf(whole, whole.length - 5));
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("malformed");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    private void rawCommit(String body) throws Exception {
        commit = gitWithInput(body.getBytes(java.nio.charset.StandardCharsets.UTF_8), "hash-object", "-w", "-t", "commit", "--literally", "--stdin");
    }

    @Test
    void install_aCommitWithoutATreeLine_isRefusedAsNoCommit_notACrash() throws Exception {
        repoWithTree();
        opt();

        rawCommit("author t <t@t> 1 +0000\ncommitter t <t@t> 1 +0000\n\nno tree line\n");
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("is not a commit");
    }

    @Test
    void install_aTreeLineThatIsNotTheFirstLineOfTheCommit_isNotTheCommitsTree() throws Exception {
        repoWithTree();
        opt();
        var tree = git("rev-parse", commit + "^{tree}");

        rawCommit("author t <t@t> 1 +0000\ntree " + tree + "\n\nthe tree line is not first\n");
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("is not a commit");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_aBlobWhoseBytesReadAsATree_isNotWalkedAsOne_neitherAsTheRootNorForASubdir() throws Exception {
        repoWithTree();
        opt();
        var asRoot = gitWithInput(treeBody("100644", "a.txt", git("rev-parse", commit + ":a.txt")), "hash-object", "-w", "--stdin");
        var asSubdirParent = gitWithInput(treeBody("40000", "sub", git("rev-parse", commit + ":bin")), "hash-object", "-w", "--stdin");

        rawCommit("tree " + asRoot + "\nauthor t <t@t> 1 +0000\ncommitter t <t@t> 1 +0000\n\nraw\n");
        var plain = install();

        assertThat(plain.rc()).as(plain.err()).isEqualTo(REFUSE);
        assertThat(plain.err()).contains("is not a tree");
        rawCommit("tree " + asSubdirParent + "\nauthor t <t@t> 1 +0000\ncommitter t <t@t> 1 +0000\n\nraw\n");
        var sub = install("--subdir", "sub");

        assertThat(sub.rc()).as(sub.err()).isEqualTo(REFUSE);
        assertThat(sub.err()).contains("no files under");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_anEmptySubdir_isRefused_nothingIsInstalled() throws Exception {
        repoWithTree();
        opt();
        var empty = gitWithInput(new byte[0], "hash-object", "-w", "-t", "tree", "--stdin");

        commitOverRawTree(treeBody("40000", "sub", empty));
        var out = install("--subdir", "sub");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("no files under");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void trust_aFifoAsATrustedPath_isJudgedWithoutBlocking() throws Exception {
        var pipe = mkfifo(fx.tools.resolve("pipe"));

        var out = fx.call().softLimit(10).trust(pipe).run("canon");

        assertThat(out.rc()).as("opening the last component of a chain blocking waits for a writer for ever: " + out.err()).isNotEqualTo(-1);
    }

    @Test
    void hostRead_aSuccessfulTool_passesItsStderrOn() throws Exception {
        var noisy = tool("noisy", "echo out\necho 'a warning' >&2");

        var out = fx.call().run("host-read", "--", noisy.toString());

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).isEqualTo("out\n");
        assertThat(out.err()).contains("a warning");
    }

    @Test
    void install_aStaleDirectoryHoldingASymlinkToADirectory_isRemoved_theLinkTargetIsUntouched() throws Exception {
        repoWithTree();
        opt();
        assertThat(install().rc()).isEqualTo(OK);
        var stale = RootIoFixture.dir(fx.root.resolve("opt/ops/stale"), "rwxr-xr-x");
        var kept = Files.writeString(fx.decoy.resolve("kept.txt"), "keep\n");

        Files.createSymbolicLink(stale.resolve("link"), fx.decoy);
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(stale).doesNotExist();
        assertThat(fx.text(kept)).isEqualTo("keep\n");
    }

    @Test
    void install_createsItsSubdirectoriesWorldReadable_andReportsTheFileCount() throws Exception {
        repoWithTree();
        opt();

        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(perms(fx.root.resolve("opt/ops/bin"))).isEqualTo("rwxr-xr-x");
        assertThat(out.out()).isEqualTo("installed 2 files from " + commit + "\n");
    }

    @Test
    void install_aGitAnswerWhoseLastByteIsMissing_isRefusedAsCutShort_nothingIsInstalled() throws Exception {
        repoWithTree();
        opt();
        useGit(fx.tool("truncating-git", "/usr/bin/git \"$@\" | /usr/bin/head -c -1"));

        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("cut short");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void hostRead_aToolThatDoesNotAnswerInTime_isUnreadable_byRootIosOwnBound() throws Exception {
        var slow = tool("slow", "exec sleep 20");
        var original = Files.readString(fx.rootIo);
        var patched = original.replace("TOOL_TIMEOUT = 120", "TOOL_TIMEOUT = 3");

        assertThat(patched).as("root-io names one bound for every tool it runs: TOOL_TIMEOUT = 120").isNotEqualTo(original);
        Files.writeString(fx.rootIo, patched);
        var out = fx.call().softLimit(15).run("host-read", "--", slow.toString());

        assertThat(out.rc()).as("root-io must give up on the tool by itself: " + out.err()).isEqualTo(UNREADABLE);
    }

    @Test
    void install_anExistingDestinationRoot_isSetTo0755() throws Exception {
        repoWithTree();
        opt();
        var dest = RootIoFixture.dir(fx.root.resolve("opt/ops"), "rwx------");

        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(perms(dest)).isEqualTo("rwxr-xr-x");
    }

    @ParameterizedTest(name = "without {0}")
    @ValueSource(strings = {"--src", "--commit", "--dest"})
    void install_aMissingOption_isAUsageError(String missing) throws Exception {
        repoWithTree();
        opt();
        var args = new ArrayList<>(List.of("install-from-commit", "--src", repo.toString(), "--commit", commit, "--dest", "/opt/ops"));
        var at = args.indexOf(missing);

        args.remove(at);
        args.remove(at);
        var out = fx.call().run(args.toArray(String[]::new));

        assertThat(out.rc()).as(out.err()).isEqualTo(USAGE);
    }

    // ---- C-V231-R1 (round 1 of PR #231): root's git runs pinned, leaves open as files, refusals are one line --------

    @ParameterizedTest(name = "{0} group-writable")
    @ValueSource(strings = {"src", "src/.git", "src/.git/objects"})
    void install_aSourceChainWithAGroupWritableComponent_isRefused_nothingIsInstalled(String component) throws Exception {
        repoWithTree();
        opt();
        RootIoFixture.mode(tmp.resolve(component), "rwxrwxr-x");

        var out = install();

        assertThat(out.rc()).as("the source is walked under the same rule as every other path: " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("source");
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_everyGitCallCarriesThePinnedArgv_hooksFsmonitorAndProtocolOff() throws Exception {
        repoWithTree();
        opt();
        var record = fx.base.resolve("git-argv");

        useGit(fx.tool("argv-git", "echo \"ARGV=$*\" >> " + record + "\nexec /usr/bin/git \"$@\""));
        var out = install();
        var calls = Files.readAllLines(record);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(calls).as("git was called").isNotEmpty();
        assertThat(calls).allSatisfy(call -> assertThat(call).contains("core.hooksPath=/dev/null", "core.fsmonitor=false", "protocol.allow=never"));
    }

    @Test
    void write_appendToAFifoWithNoReader_isRefused_andNeverBlocks() throws Exception {
        fifo("pipe");

        var out = fx.call().softLimit(10).stdin("x").run("write", "--append", "/etc/pipe");

        assertThat(out.rc()).as("an open for write waits for a reader for ever: " + out.err()).isEqualTo(REFUSE);
    }

    @Test
    void path_aTrailingSlashOnAFilePath_isRefused_forReadExistsAndWrite() throws Exception {
        fx.file("/etc/f", "secret\n");

        var read = fx.call().run("read", "/etc/f/");
        var exists = fx.call().run("read", "--exists", "/etc/f/");
        var write = fx.call().stdin("x").run("write", "/etc/new/");

        assertThat(read.rc()).as("read: " + read.err()).isEqualTo(REFUSE);
        assertThat(read.out()).isEmpty();
        assertThat(exists.rc()).as("exists: " + exists.err()).isEqualTo(REFUSE);
        assertThat(write.rc()).as("write: " + write.err()).isEqualTo(REFUSE);
        assertThat(fx.root.resolve("etc/new")).doesNotExist();
    }

    @Test
    void exists_aLinkToAFile_isRefused_neverPresent() throws Exception {
        fx.file("/etc/real", "x\n");
        Files.createSymbolicLink(fx.root.resolve("etc/link"), fx.root.resolve("etc/real"));

        var out = fx.call().run("read", "--exists", "/etc/link");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("symlink");
    }

    @Test
    void hostRead_exitZeroWithOnlyStderr_isUnreadable_notAnEmptyRead() throws Exception {
        var getent = tool("getent", "echo oops >&2");

        var out = fx.call().run("host-read", "--", getent.toString(), "passwd", "root");

        assertThat(out.rc()).as("rc 0 and nothing on stdout is not an answer: " + out.err()).isEqualTo(UNREADABLE);
        assertThat(out.err()).startsWith("UNREADABLE").contains("oops");
    }

    @Test
    void refusal_isOneLine_aToolsMultiLineStderr_andAPathWithANewline() throws Exception {
        var noisy = tool("noisy", "printf 'first\\nsecond\\n' >&2\nexit 1");

        var tool = fx.call().run("host-read", "--", noisy.toString());
        var path = fx.call().run("read", "/etc/a\nb");

        assertThat(tool.rc()).isEqualTo(UNREADABLE);
        assertThat(tool.err().stripTrailing().lines().count()).as("one line: " + tool.err()).isEqualTo(1);
        assertThat(path.rc()).isEqualTo(ABSENT);
        assertThat(path.err().stripTrailing().lines().count()).as("one line: " + path.err()).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"TERM", "INT"})
    void signal_interruptsAHostRead_asTheRefusalRcWithOneLine_noTraceback(String signal) throws Exception {
        var ready = fx.base.resolve("ready");
        var slow = tool("slow", "touch " + ready + "\nexec sleep 5");
        var killer = fx.caller.getParent().resolve("killer");

        Files.writeString(killer, "#!/bin/sh\n\"$@\" &\np=$!\nwhile [ ! -e " + ready + " ]; do sleep 0.1; done\nkill -" + signal + " $p\nwait $p\nexit $?\n");
        RootIoFixture.mode(killer, "rwxr-xr-x");

        var out = fx.call().caller(killer).softLimit(30).run("host-read", "--", slow.toString());

        assertThat(out.rc()).as("a signal is a refusal: " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).doesNotContain("Traceback").startsWith("REFUSE").contains(signal);
        assertThat(out.err().stripTrailing().lines().count()).as("one line: " + out.err()).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0} swapped for a symlink just before it is opened")
    @ValueSource(strings = {"stale", "inner"})
    void install_aStaleDirectorySwappedForASymlinkBeforeItIsOpenedForRemoval_isFail_theLinkTargetIsUntouched(String swapped) throws Exception {
        repoWithTree();
        opt();
        RootIoFixture.dir(fx.root.resolve("opt/ops"), "rwxr-xr-x");
        var stale = RootIoFixture.dir(fx.root.resolve("opt/ops/stale"), "rwxr-xr-x");
        var inner = RootIoFixture.dir(stale.resolve("inner"), "rwxr-xr-x");

        Files.writeString(inner.resolve("old.txt"), "old\n");
        Files.writeString(fx.decoy.resolve("keep.txt"), "keep\n");

        var out = fx.call().swap(swapped, fx.decoy).run("install-from-commit", "--src", repo.toString(), "--commit", commit, "--dest", "/opt/ops");

        assertThat(out.rc()).as("the lstat saw a directory, the open must not follow the link that replaced it: " + out.err()).isEqualTo(FAIL);
        assertThat(fx.decoy.resolve("keep.txt")).as("what the link points to is never wiped").exists();
    }

    @Test
    void install_aTreeFileOverAnExistingDirectory_isFail_andNoLaterFileIsWritten_filesGoInSortedOrder() throws Exception {
        repo = Files.createDirectories(tmp.resolve("src"));
        gitInitQuiet();
        Files.createDirectories(repo.resolve("a"));
        Files.writeString(repo.resolve("a/z"), "z\n");
        Files.writeString(repo.resolve("b"), "b\n");
        git("add", "-A");
        git("commit", "-q", "-m", "c1");
        commit = git("rev-parse", "HEAD");
        opt();
        RootIoFixture.dir(fx.root.resolve("opt/ops"), "rwxr-xr-x");
        RootIoFixture.dir(fx.root.resolve("opt/ops/a"), "rwxr-xr-x");
        var inDest = RootIoFixture.dir(fx.root.resolve("opt/ops/a/z"), "rwxr-xr-x");

        Files.writeString(inDest.resolve("keep"), "keep\n");
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
        assertThat(out.err()).contains("is a directory");
        assertThat(fx.root.resolve("opt/ops/b")).as("a/z sorts before b: the failure comes first, b is never written").doesNotExist();
        assertThat(inDest.resolve("keep")).exists();
    }

    @Test
    void hostRead_aToolThatReadsStdin_getsEndOfFile_neverTheCallersInput() throws Exception {
        var reader = tool("reader", "cat");

        var out = fx.call().stdin("the caller's secret\n").run("host-read", "--", reader.toString());

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).as("the tool's stdin is /dev/null, not root-io's").isEmpty();
    }

    // ---- C-V231-R1 round 2: survivors of the mutant tally get their killers -----------------------------------------------------------

    @Test
    void read_theRootPathOfTheHost_isAnUnreadableDirectory_existsIsPresent_listIsItsNames() throws Exception {
        // --root at the seam anchor makes "/" the host root: no path component is left, which is the case the empty-path branch handles
        var atTheAnchor = fx.base.toString();
        var read = fx.call().root(atTheAnchor).run("read", "/");
        var exists = fx.call().root(atTheAnchor).run("read", "--exists", "/");
        var list = fx.call().root(atTheAnchor).run("read", "--list", "/");

        assertThat(read.rc()).as(read.err()).isEqualTo(UNREADABLE);
        assertThat(read.err()).contains("is a directory");
        assertThat(exists.rc()).as(exists.err()).isEqualTo(OK);
        assertThat(list.out()).isEqualTo("decoy\nops\nroot\ntools\n");
    }

    @Test
    void write_theRootPathOfTheHost_isFail_namingTheRoot() throws Exception {
        var out = fx.call().root(fx.base.toString()).stdin("x").run("write", "/");

        assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
        assertThat(out.err()).contains("cannot write the root");
    }

    @Test
    void list_ofManyNamesCreatedInAScrambledOrder_isSorted_whateverOrderTheFilesystemKeeps() throws Exception {
        var scrambled = List.of(7, 2, 11, 5, 0, 9, 3, 10, 1, 8, 4, 6);

        for (var n : scrambled) {
            fx.file("/etc/d/n%02d".formatted(n), "x");
        }
        var out = fx.call().run("read", "--list", "/etc/d");
        var expected = new StringBuilder();

        for (var n = 0; n < scrambled.size(); n++) {
            expected.append("n%02d\n".formatted(n));
        }
        assertThat(out.out()).isEqualTo(expected.toString());
    }

    @Test
    void install_aSourcePathWithANewline_isRefused_itWouldBeCutIntoTwoLines() throws Exception {
        repoWithTree();
        opt();

        var out = fx.call().run("install-from-commit", "--src", repo + "\nx", "--commit", commit, "--dest", "/opt/ops");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("cannot be handed to git");
    }

    @Test
    void write_aWriteThatFailsAfterTheTempFileExists_leavesNoTempFile() throws Exception {
        var limited = fx.caller.getParent().resolve("limited");

        Files.writeString(limited, "#!/bin/sh\nulimit -f 1\n\"$@\"\nexit $?\n");
        RootIoFixture.mode(limited, "rwxr-xr-x");

        var out = fx.call().caller(limited).stdin("x".repeat(8192)).run("write", "/etc/big");

        assertThat(out.rc()).as("the file-size limit makes the write fail: " + out.err()).isEqualTo(FAIL);
        assertThat(fx.root.resolve("etc/big")).doesNotExist();
        try (var left = Files.list(fx.root.resolve("etc"))) {
            assertThat(left.map(p -> p.getFileName().toString()).toList()).as("no .root-io.*.tmp is left behind").isEmpty();
        }
    }

    @Test
    void install_aDestinationDirectoryRootIoCannotOpen_isFail_withTheFailStateWord() throws Exception {
        assumeUnprivileged();
        repoWithTree();
        opt();
        RootIoFixture.dir(fx.root.resolve("opt/ops"), "rwxr-xr-x");
        var locked = RootIoFixture.dir(fx.root.resolve("opt/ops/bin"), "rwxr-xr-x");

        RootIoFixture.mode(locked, "---------");
        try {
            var out = install();

            assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
            assertThat(out.err()).startsWith("FAIL:");
        } finally {
            RootIoFixture.mode(locked, "rwxr-xr-x");
        }
    }

    @Test
    void stdout_closedBeforeRootIoAnswers_isFail_notRc120_noInterpreterMessage() throws Exception {
        var gone = fx.caller.getParent().resolve("gone");
        var closed = fx.base.resolve("reader-closed");

        // the reader closes its end of the pipe, then writes the marker; root-io starts only when the marker exists (no sleep guesses the order)
        Files.writeString(gone, "#!/bin/sh\nrc=$( { { while [ ! -e " + closed + " ]; do :; done; \"$@\"; echo $? >&3; } | { exec <&-; : > " + closed + "; sleep 3; }; } 3>&1 )\n"
                                + "echo \"$rc\" >&2\nexit \"$rc\"\n");
        RootIoFixture.mode(gone, "rwxr-xr-x");

        var out = fx.call().caller(gone).softLimit(30).run("canon");

        assertThat(out.rc()).as("the reader of stdout is gone before root-io writes: " + out.err()).isEqualTo(FAIL);
        assertThat(out.err()).doesNotContain("Exception ignored");
        assertThat(out.err()).startsWith("FAIL:").contains("stdout");
    }

    // ---- C-V231-R2 (round 3 of PR #231) -------------------------------------------------------------------------------------------

    private static List<String> oneLine(String err) {
        return err.stripTrailing().lines().toList();
    }

    /// Every path below `dir` (files and directories), as the host path root-io would print it for `dest`.
    private List<String> pathsBelow(Path dir, String dest) throws IOException {
        try (var walk = Files.walk(dir)) {
            return walk.filter(p -> !p.equals(dir)).map(p -> dest + "/" + dir.relativize(p)).sorted().toList();
        }
    }

    @Test
    void install_aRefusalAfterAFileWasWritten_isFail_namingWhatWasWritten() throws Exception {
        repoWithTree();
        opt();
        var dest = RootIoFixture.dir(fx.root.resolve("opt/ops"), "rwxr-xr-x");

        RootIoFixture.dir(dest.resolve("bin"), "rwxrwxr-x");
        var out = install();

        assertThat(out.rc()).as("a.txt is installed before bin is walked, so REFUSE (nothing written) would be a lie: " + out.err()).isEqualTo(FAIL);
        assertThat(out.err()).startsWith("FAIL:").contains("group/other-writable").contains("/opt/ops/a.txt");
        assertThat(oneLine(out.err())).hasSize(1);
        assertThat(fx.text(dest.resolve("a.txt"))).isEqualTo("one\n");
    }

    @Test
    void install_aRefusalBeforeAnyWrite_staysRefuse() throws Exception {
        repoWithTree();
        opt();
        var dest = RootIoFixture.dir(fx.root.resolve("opt/ops"), "rwxr-xr-x");

        RootIoFixture.mode(tmp.resolve("src/.git/objects"), "rwxrwxr-x");
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).startsWith("REFUSE:");
        assertThat(pathsBelow(dest, "/opt/ops")).isEmpty();
    }

    @ParameterizedTest(name = "SIGTERM after change {0}")
    @ValueSource(ints = {1, 2, 3, 4})
    void install_aSigtermAfterTheNthChange_isFail_namingEverythingWrittenSoFar(int n) throws Exception {
        repoWithTree();
        opt();
        var out = fx.call().termAfter(n).run("install-from-commit", "--src", repo.toString(), "--commit", commit, "--dest", "/opt/ops");
        var dest = fx.root.resolve("opt/ops");

        assertThat(out.rc()).as("a signal after the first change is no refusal: " + out.err()).isEqualTo(FAIL);
        assertThat(out.err()).startsWith("FAIL:").contains("SIGTERM").doesNotContain("Traceback");
        assertThat(oneLine(out.err())).hasSize(1);
        var onDisk = Files.exists(dest) ? pathsBelow(dest, "/opt/ops") : List.<String>of();

        assertThat(onDisk).as("what is on disk is named: " + out.err()).allSatisfy(path -> assertThat(out.err()).contains(path));
        assertThat(Files.exists(dest) ? onDisk.stream().filter(p -> p.contains(".root-io.")).toList() : List.of()).as("no temp file is left").isEmpty();
    }

    @Test
    void install_aSigtermAfterAChangeThatNeverComes_isNotDelivered_theInstallIsComplete() throws Exception {
        repoWithTree();
        opt();

        var out = fx.call().termAfter(5).run("install-from-commit", "--src", repo.toString(), "--commit", commit, "--dest", "/opt/ops");

        assertThat(out.rc()).as("the install makes four changes (dest, a.txt, bin, bin/run.sh); the fifth never comes: " + out.err()).isEqualTo(OK);
        assertThat(fx.text(fx.root.resolve("opt/ops/a.txt"))).isEqualTo("one\n");
    }

    @Test
    void write_aSigtermAfterTheReplaceIsNoted_isFail_namingTheTarget_noTempLeft() throws Exception {
        var out = fx.call().termAfter(1).stdin("x").run("write", "/etc/never");

        assertThat(out.rc()).as("the signal comes after the replace is noted and before it is made: " + out.err()).isEqualTo(FAIL);
        assertThat(out.err()).startsWith("FAIL:").contains("SIGTERM").contains("/etc/never");
        assertThat(fx.root.resolve("etc/never")).doesNotExist();
        try (var left = Files.list(fx.root.resolve("etc"))) {
            assertThat(left.toList()).as("no temp file is left").isEmpty();
        }
    }

    @Test
    void write_appendThatFailsHalfWay_isFail_namingTheFileItAppendedTo() throws Exception {
        var limited = scriptInCutover("limited-append", "#!/bin/sh\nulimit -f 1\n\"$@\"\nexit $?\n");

        var out = fx.call().caller(limited).stdin("x".repeat(8192)).run("write", "--append", "/etc/ledger");

        assertThat(out.rc()).as("the file-size limit makes the append fail: " + out.err()).isEqualTo(FAIL);
        assertThat(out.err()).startsWith("FAIL:").contains("/etc/ledger");
        assertThat(Files.size(fx.root.resolve("etc/ledger"))).as("part of the data is in the file").isPositive();
    }

    @ParameterizedTest(name = "a planted {0}")
    @ValueSource(strings = {"file", "symlink"})
    void write_aLeftoverTempFileWithTheNameRootIoWouldUse_isRefused_neverRc0WithACorruptedFile(String kind) throws Exception {
        var secret = fx.base.resolve("elsewhere");
        var etc = fx.root.resolve("etc");
        var plant = "file".equals(kind) ? "printf LEFTOVER > " + etc + "/.root-io.$$.tmp" : "ln -s " + secret + " " + etc + "/.root-io.$$.tmp";
        var planter = scriptInCutover("planter", "#!/bin/sh\n" + plant + "\nexec \"$@\"\n");

        Files.writeString(secret, "KEEP");
        var out = fx.call().caller(planter).stdin("hi\n").run("write", "/etc/target");

        assertThat(out.rc()).as("an earlier killed run left the temp name behind (its pid, reused): " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).startsWith("REFUSE:").contains(".root-io.").contains("already exists");
        assertThat(fx.root.resolve("etc/target")).doesNotExist();
        assertThat(fx.text(secret)).as("a link is never followed").isEqualTo("KEEP");
        try (var left = Files.list(etc)) {
            assertThat(left.map(p -> p.getFileName().toString()).toList()).as("only the planted leftover is there: root-io did not touch it").hasSize(1);
        }
        if ("file".equals(kind)) {
            try (var left = Files.list(etc)) {
                assertThat(fx.text(left.findFirst().orElseThrow())).isEqualTo("LEFTOVER");
            }
        }
    }

    @Test
    void install_aSourceWithAlternates_isRefused_namingTheFile_beforeGitRuns() throws Exception {
        repoWithTree();
        opt();
        var record = fx.base.resolve("git-ran");

        Files.createDirectories(repo.resolve(".git/objects/info"));
        Files.writeString(repo.resolve(".git/objects/info/alternates"), fx.base.resolve("second-store") + "\n");
        useGit(fx.tool("recording-git", "echo ran >> " + record + "\nexec /usr/bin/git \"$@\""));
        var out = install();

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("alternates").contains(repo.resolve(".git/objects/info/alternates").toString());
        assertThat(record).as("git never ran").doesNotExist();
        assertThat(fx.root.resolve("opt/ops")).doesNotExist();
    }

    @Test
    void install_aSourceWithAnEmptyAlternatesFile_isStillRefused() throws Exception {
        repoWithTree();
        opt();
        Files.createDirectories(repo.resolve(".git/objects/info"));
        Files.writeString(repo.resolve(".git/objects/info/alternates"), "");

        var out = install();

        assertThat(out.rc()).as("any alternates file is a refusal, whatever it holds: " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("alternates");
    }

    /// A source repo holding exactly these files (path, content, path, content, ...), committed.
    private void repoOf(String... pathsAndContents) throws Exception {
        repo = Files.createDirectories(tmp.resolve("src"));
        gitInitQuiet();
        for (var i = 0; i < pathsAndContents.length; i += 2) {
            var file = repo.resolve(pathsAndContents[i]);

            Files.createDirectories(file.getParent());
            Files.writeString(file, pathsAndContents[i + 1]);
        }
        git("add", "-A");
        git("commit", "-q", "-m", "c1");
        commit = git("rev-parse", "HEAD");
    }

    @Test
    void install_aSigtermAfterTenChanges_namesTheFirstEightAndCountsTheRest() throws Exception {
        var files = new ArrayList<String>();

        for (var i = 0; i < 10; i++) {
            files.add("f" + i);
            files.add("x\n");
        }
        repoOf(files.toArray(String[]::new));
        opt();
        var out = fx.call().termAfter(10).run("install-from-commit", "--src", repo.toString(), "--commit", commit, "--dest", "/opt/ops");

        assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
        assertThat(out.err()).contains("new directory").contains("/opt/ops/f0").contains("/opt/ops/f6").doesNotContain("/opt/ops/f7").contains("and 2 more");
    }

    @Test
    void install_aRefusalBeforeTheFirstWrite_intoAnExistingDest_staysRefuse() throws Exception {
        repoOf("adir/f", "x\n");
        opt();
        var dest = RootIoFixture.dir(fx.root.resolve("opt/ops"), "rwxr-xr-x");

        RootIoFixture.dir(dest.resolve("adir"), "rwxrwxr-x");
        var out = install();

        assertThat(out.rc()).as("nothing was written, and an unchanged mode of dest is no change: " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).startsWith("REFUSE:");
        assertThat(dest.resolve("adir").toFile().list()).isEmpty();
    }

    @Test
    void install_aSigtermBeforeTheModeOfAnExistingDestIsChanged_namesTheMode_andLeavesIt() throws Exception {
        repoWithTree();
        opt();
        var dest = RootIoFixture.dir(fx.root.resolve("opt/ops"), "rwx------");
        var out = fx.call().termAfter(1).run("install-from-commit", "--src", repo.toString(), "--commit", commit, "--dest", "/opt/ops");

        assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
        assertThat(out.err()).contains("mode of").contains("/opt/ops");
        assertThat(perms(dest)).isEqualTo("rwx------");
    }

    @Test
    void install_aSigtermAmongTheRemovalsOfStaleThings_namesWhatItRemoved() throws Exception {
        repoWithTree();
        opt();
        var dest = RootIoFixture.dir(fx.root.resolve("opt/ops"), "rwxr-xr-x");

        Files.writeString(dest.resolve("stale.txt"), "old\n");
        Files.writeString(RootIoFixture.dir(dest.resolve("olddir"), "rwxr-xr-x").resolve("x"), "old\n");
        var out = fx.call().termAfter(5).run("install-from-commit", "--src", repo.toString(), "--commit", commit, "--dest", "/opt/ops");

        assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
        assertThat(out.err()).contains("removed /opt/ops/stale.txt").contains("removed /opt/ops/olddir and what is in it");
    }

    @ParameterizedTest(name = "--seam-term-after {0}")
    @ValueSource(strings = {"0", "-1", "--1", "x", "", "01", "\u00b2"})
    void seam_aTermHookThatIsNoPositiveInteger_isAUsageError(String value) throws Exception {
        var out = fx.call().raw(fx.rootIo.toString(), "--root", fx.root.toString(), "--seam-anchor", fx.base.toString(), "--seam-uid", Integer.toString(fx.uid),
                                "--seam-term-after", value, "canon");

        assertThat(out.rc()).as(out.err()).isEqualTo(USAGE);
    }

    @Test
    void seam_aTermHookWithoutTheSeam_isAUsageError() throws Exception {
        var out = fx.call().noSeam().raw(fx.rootIo.toString(), "--root", fx.root.toString(), "--seam-term-after", "1", "canon");

        assertThat(out.rc()).as(out.err()).isEqualTo(USAGE);
    }

    @Test
    void install_aDestinationParentRootIoCannotOpen_isFail_withNothingChanged() throws Exception {
        assumeUnprivileged();
        repoWithTree();
        opt();
        var opt = fx.root.resolve("opt");

        RootIoFixture.mode(opt, "---------");
        try {
            var out = install();

            assertThat(out.rc()).as("a lookup that fails before any change is a FAIL, not an ABSENT: " + out.err()).isEqualTo(FAIL);
            assertThat(out.err()).startsWith("FAIL:").doesNotContain("may have changed");
        } finally {
            RootIoFixture.mode(opt, "rwxr-xr-x");
        }
    }
}
