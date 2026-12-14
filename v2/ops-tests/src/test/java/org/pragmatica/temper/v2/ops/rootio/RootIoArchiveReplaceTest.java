package org.pragmatica.temper.v2.ops.rootio;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Amendment 1 (CTO 2026-12-13): a controller directory is OURS iff it is a directory owned by the trusted uid, writable by no one else, holding `.temper-install-managed`
/// with exactly the marker line. `install-archive` writes the marker into the staged tree before the rename; `--replace` swaps a new tree in for an OURS directory by ONE
/// renameat2 RENAME_EXCHANGE. The atomicity proof: root-io is stopped (the seam's term hook) before each of its host changes in turn, and after every stop the
/// destination is either the OLD tree (same inode, old bytes) or the NEW tree (another inode, new bytes) - never absent and never a mixture; it changes over at the exchange
/// alone. An in-place write keeps the old inode with new bytes, which no stop point allows.
class RootIoArchiveReplaceTest {
    static final int OK = 0;
    static final int REFUSE = 12;
    static final int FAIL = 13;
    static final String SHA40 = "0123456789abcdef0123456789abcdef01234567";
    static final String DEST = "/srv/temper/controller-" + SHA40;
    static final String MARK = ".temper-install-managed";
    static final String MARKER = "# managed-by: temper-install (replaced on update; do not edit)\n";

    @TempDir
    Path tmp;

    RootIoFixture fx;
    Path srvTemper;
    Path dest;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
        RootIoFixture.dir(fx.root.resolve("srv"), "rwxr-xr-x");
        srvTemper = RootIoFixture.dir(fx.root.resolve("srv/temper"), "rwxr-xr-x");
        dest = srvTemper.resolve("controller-" + SHA40);
    }

    @AfterEach
    void makeWritable() throws Exception {
        try (var all = Files.walk(fx.root)) {
            for (var p : all.filter(p -> Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)).toList()) {
                RootIoFixture.mode(p, "rwxr-xr-x");
            }
        }
    }

    private RootIoFixture.Out install(byte[] archive, String... flags) throws Exception {
        var argv = new java.util.ArrayList<String>(List.of("install-archive"));

        argv.addAll(List.of(flags));
        argv.addAll(List.of("--sha256", RootIoArchiveTest.sha(archive), DEST));
        return fx.call().stdinBytes(archive).run(argv.toArray(String[]::new));
    }

    private static byte[] release(String content) throws Exception {
        return RootIoArchiveTest.zip(RootIoArchiveTest.E.file("a", content), RootIoArchiveTest.E.file("d/b", content + "-b"));
    }

    private Object inode() throws Exception {
        return Files.readAttributes(dest, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).fileKey();
    }

    private List<String> leftovers() throws Exception {
        try (var list = Files.list(srvTemper)) {
            return list.map(p -> p.getFileName().toString()).filter(n -> n.startsWith(".root-io")).toList();
        }
    }

    @Test
    void theStagedTreeCarriesTheMarkerReadOnly() throws Exception {
        assertThat(install(release("OLD")).rc()).isEqualTo(OK);
        assertThat(dest.resolve(MARK)).hasContent(MARKER);
        assertThat(java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(dest.resolve(MARK)))).isEqualTo("r--r--r--");
    }

    @Test
    void anArchiveHoldingTheMarkerNameIsRefusedWhole() throws Exception {
        var archive = RootIoArchiveTest.zip(RootIoArchiveTest.E.file("a", "A"), RootIoArchiveTest.E.file(MARK, "forged\n"));
        var out = install(archive);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(dest).doesNotExist();
    }

    @Test
    void aMarkedTreeIsReplacedWholeAndNothingIsLeftBeside() throws Exception {
        assertThat(install(release("OLD")).rc()).isEqualTo(OK);

        var out = install(release("NEW"), "--replace");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(dest.resolve("a")).hasContent("NEW");
        assertThat(dest.resolve("d/b")).hasContent("NEW-b");
        assertThat(dest.resolve(MARK)).hasContent(MARKER);
        assertThat(java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(dest))).isEqualTo("r-xr-xr-x");
        assertThat(leftovers()).as("<<the replaced tree is removed>>").isEmpty();
    }

    /// Stop k comes right before root-io's k-th host change of a --replace: 1 the staging directory, 2 the exchange, 3 the removal of the replaced tree.
    @ParameterizedTest(name = "stop before change {0}")
    @ValueSource(ints = {1, 2, 3})
    void aStopAtAnyChangeLeavesTheDestinationWholeOldOrWholeNewNeverAbsent(int k) throws Exception {
        assertThat(install(release("OLD")).rc()).isEqualTo(OK);

        var oldInode = inode();
        var archive = release("NEW");
        var out = fx.call().termAfter(k).stdinBytes(archive).run("install-archive", "--replace", "--sha256", RootIoArchiveTest.sha(archive), DEST);

        assertThat(out.rc()).as("<<a stop after a change is FAIL>> " + out.err()).isEqualTo(FAIL);
        assertThat(Files.isDirectory(dest, LinkOption.NOFOLLOW_LINKS)).as("<<the destination is never absent>>").isTrue();
        if (k < 3) {
            assertThat(inode()).as("<<before the exchange the destination is the old directory>>").isEqualTo(oldInode);
            assertThat(List.of(Files.readString(dest.resolve("a")), Files.readString(dest.resolve("d/b")))).as("<<old, whole>>").containsExactly("OLD", "OLD-b");
        } else {
            assertThat(inode()).as("<<after the exchange the destination is another directory>>").isNotEqualTo(oldInode);
            assertThat(List.of(Files.readString(dest.resolve("a")), Files.readString(dest.resolve("d/b")))).as("<<new, whole>>").containsExactly("NEW", "NEW-b");
        }
        assertThat(dest.resolve(MARK)).hasContent(MARKER);
    }

    @Test
    void theDestinationChangesInodeOnlyByTheExchange() throws Exception {
        assertThat(install(release("OLD")).rc()).isEqualTo(OK);

        var oldInode = inode();

        assertThat(install(release("NEW"), "--replace").rc()).isEqualTo(OK);
        assertThat(inode()).as("<<a new directory took the name; the old one was never written into>>").isNotEqualTo(oldInode);
    }

    @Test
    void anUnmarkedDirectoryIsRefusedAndKept() throws Exception {
        var existing = RootIoFixture.dir(dest, "rwxr-xr-x");

        Files.writeString(existing.resolve("KEEP"), "KEEP\n");
        RootIoFixture.mode(existing.resolve("KEEP"), "rw-r--r--");

        var out = install(release("NEW"), "--replace");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains(MARK);
        assertThat(existing.resolve("KEEP")).hasContent("KEEP\n");
        assertThat(existing.resolve("a")).doesNotExist();
        assertThat(leftovers()).isEmpty();
    }

    /// root-io ours_controller's byte compare (it reads len(MARKER)+1 bytes, so MARKER plus one byte is a row of its own, and so is MARKER without its newline): a
    /// regular marker file owned by the trusted uid whose bytes are not MARKER is REFUSED by name and the directory is kept byte for byte (v347d m3 survived without
    /// these rows in the selection).
    @ParameterizedTest(name = "marker bytes: {0}")
    @ValueSource(strings = {"other", "trailing", "truncated", "empty"})
    void aMarkerWithOtherBytesIsRefused(String variant) throws Exception {
        var existing = RootIoFixture.dir(dest, "rwxr-xr-x");
        var bytes = switch (variant) {
            case "other" -> "# managed-by: someone else\n";
            case "trailing" -> MARKER + "x";
            case "truncated" -> MARKER.substring(0, MARKER.length() - 1);
            default -> "";
        };

        Files.writeString(existing.resolve(MARK), bytes);
        RootIoFixture.mode(existing.resolve(MARK), "r--r--r--");
        Files.writeString(existing.resolve("KEEP"), "KEEP\n");
        RootIoFixture.mode(existing.resolve("KEEP"), "rw-r--r--");

        var before = inode();
        var out = install(release("NEW"), "--replace");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains(MARK + " is not the marker: not ours");
        assertThat(inode()).isEqualTo(before);
        assertThat(existing.resolve(MARK)).hasContent(bytes);
        assertThat(existing.resolve("KEEP")).hasContent("KEEP\n");
        assertThat(existing.resolve("a")).doesNotExist();
        assertThat(leftovers()).isEmpty();
    }

    @Test
    void aSymlinkAtTheDestinationIsRefusedAndNothingIsWrittenBehindIt() throws Exception {
        var behind = RootIoFixture.dir(fx.decoy.resolve("tree"), "rwxr-xr-x");

        Files.writeString(behind.resolve(MARK), MARKER);
        RootIoFixture.mode(behind.resolve(MARK), "r--r--r--");
        Files.createSymbolicLink(dest, behind);

        var out = install(release("NEW"), "--replace");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(behind.resolve("a")).doesNotExist();
        assertThat(Files.isSymbolicLink(dest)).isTrue();
    }

    @Test
    void aGroupWritableMarkedDirectoryIsRefused() throws Exception {
        assertThat(install(release("OLD")).rc()).isEqualTo(OK);
        RootIoFixture.mode(dest, "rwxrwxr-x");

        var out = install(release("NEW"), "--replace");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(dest.resolve("a")).hasContent("OLD");
    }

    @Test
    void aMarkedDirectoryNotOwnedByTheTrustedUidIsRefused() throws Exception {
        assertThat(install(release("OLD")).rc()).isEqualTo(OK);

        var archive = release("NEW");
        // seam uid + 1: every component is foreign, so the walk refuses at the anchor; a non-root build cannot chown one leaf (the same Walker.check line refuses both)
        var out = fx.call().seamUid(fx.uid + 1).stdinBytes(archive).run("install-archive", "--replace", "--sha256", RootIoArchiveTest.sha(archive), DEST);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(dest.resolve("a")).hasContent("OLD");
    }

    @Test
    void replaceOfAnAbsentDestinationIsRefused() throws Exception {
        var out = install(release("NEW"), "--replace");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(dest).doesNotExist();
        assertThat(leftovers()).isEmpty();
    }

    @Test
    void withoutReplaceAnExistingMarkedTreeIsStillRefused() throws Exception {
        assertThat(install(release("OLD")).rc()).isEqualTo(OK);

        var out = install(release("NEW"));

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(dest.resolve("a")).hasContent("OLD");
    }

    // ---- the controller link: ours iff a symlink owned by the trusted uid whose target is the list's rule (a bare controller-<40 hex>) ----

    @Test
    void readTargetAnswersTheLinksTarget() throws Exception {
        Files.createSymbolicLink(srvTemper.resolve("controller"), Path.of("controller-" + SHA40));

        var out = fx.call().run("read", "--target", "/srv/temper/controller");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).isEqualTo("controller-" + SHA40 + "\n");
    }

    @Test
    void readTargetOfADirectoryOrAFileIsRefusedAndOfNothingIsAbsent() throws Exception {
        RootIoFixture.dir(srvTemper.resolve("controller"), "rwxr-xr-x");
        Files.writeString(srvTemper.resolve("f"), "x");
        RootIoFixture.mode(srvTemper.resolve("f"), "rw-r--r--");

        assertThat(fx.call().run("read", "--target", "/srv/temper/controller").rc()).isEqualTo(REFUSE);
        assertThat(fx.call().run("read", "--target", "/srv/temper/f").rc()).isEqualTo(REFUSE);
        assertThat(fx.call().run("read", "--target", "/srv/temper/none").rc()).isEqualTo(10);
    }

    @ParameterizedTest(name = "a link to {0} is not ours")
    @ValueSource(strings = {"/tmp", "controller-abc", "../controller-0123456789abcdef0123456789abcdef01234567", "/srv/temper/controller-0123456789abcdef0123456789abcdef01234567"})
    void anExistingLinkWithATargetTheRuleDoesNotAllowIsNeverReplaced(String target) throws Exception {
        var link = srvTemper.resolve("controller");

        Files.createSymbolicLink(link, Path.of(target));

        var out = fx.call().run("symlink", "controller-" + SHA40, "/srv/temper/controller");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(Files.readSymbolicLink(link).toString()).isEqualTo(target);
    }

    @Test
    void anExistingOursLinkIsReplacedAtomically() throws Exception {
        var link = srvTemper.resolve("controller");

        Files.createSymbolicLink(link, Path.of("controller-fedcba9876543210fedcba9876543210fedcba98"));

        var out = fx.call().run("symlink", "controller-" + SHA40, "/srv/temper/controller");

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.readSymbolicLink(link).toString()).isEqualTo("controller-" + SHA40);
    }
}
