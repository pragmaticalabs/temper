package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// Amendment 1 (CTO 2026-12-13, VM arm (a)): the controller build is not byte-reproducible, so a retry of temper-update for an installed sha met a controller-<sha> whose
/// SHA256SUMS differs and REFUSED. One invariant for what temper-install places: OURS iff root-owned, the expected type and carrying temper's marker; ours is replaced
/// atomically, not ours is REFUSED; byte equality decides SKIP versus replace only. Controller dir: the marker file `.temper-install-managed` (root-io writes it into
/// the staged tree). Link: a symlink owned by the trusted uid whose target is a bare `controller-<40 hex>` name (a link carries no marker).
class ControllerMarkerTest {
    static final String TIP = InstallFixture.TIP;
    static final String DEST = "srv/temper/controller-" + TIP;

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

    /// another build of the same tip: one jar's bytes differ, so SHA256SUMS differs (what the VM rehearsal met)
    private static java.util.Map<String, String> otherBuildFiles() throws Exception {
        var files = new LinkedHashMap<>(InstallFixture.files());

        files.put("lib/a.jar", "JAR-A-REBUILT");
        files.put("SHA256SUMS", InstallFixture.sums(files));
        return files;
    }

    private static InstallFixture.Release otherBuild() throws Exception {
        return InstallFixture.release(otherBuildFiles());
    }

    private InstallFixture.Out installed() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var out = fx.controller(fx.publish(release.zip(), release.sha()), release.sha(), "--live");

        assertThat(out.rc()).as(out.out()).isZero();
        return out;
    }

    private InstallFixture.Out refusedUntouched(InstallFixture.Release release, String needle) throws Exception {
        var zip = fx.publish(release.zip(), release.sha());
        var before = fx.snapshot();
        var out = fx.controller(zip, release.sha(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(out.out()).contains(needle);
        assertThat(fx.snapshot()).as("<<nothing written>>").isEqualTo(before);
        return out;
    }

    @Test
    void theMarkerIsOneConstantInRootIoAndTemperInstall() throws Exception {
        var rootIo = Files.readString(InstallFixture.ROOT_IO);
        var script = Files.readString(InstallFixture.SCRIPT);

        assertThat(rootIo).contains("CONTROLLER_MARK = \".temper-install-managed\"", "MARK = b\"" + TemperdUnitMarkerTest.MARKER.replace("\n", "\\n") + "\"");
        assertThat(script).contains("CONTROLLER_MARK = \".temper-install-managed\"");
    }

    @Test
    void aLiveInstallLeavesTheMarkerInTheTree() throws Exception {
        installed();
        assertThat(fx.root.resolve(DEST + "/.temper-install-managed")).hasContent(TemperdUnitMarkerTest.MARKER);
    }

    /// The VM arm (a) failure input: a marked controller-<tip> from another build of the same tip is replaced, the tree is the new build, the link names it.
    @Test
    void aMarkedTreeOfAnotherBuildOfTheSameTipIsReplacedByTheNewBuild() throws Exception {
        installed();

        var release = otherBuild();
        var out = fx.controller(fx.publish(release.zip(), release.sha()), release.sha(), "--live");

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(out.out()).containsPattern("plan controller-dir\\s+DO\\s+replace").contains("SHA256SUMS");
        assertThat(fx.root.resolve(DEST + "/lib/a.jar")).hasContent("JAR-A-REBUILT");
        assertThat(fx.root.resolve(DEST + "/SHA256SUMS")).hasContent(otherBuildFiles().get("SHA256SUMS"));
        assertThat(fx.root.resolve(DEST + "/.temper-install-managed")).hasContent(TemperdUnitMarkerTest.MARKER);
        assertThat(Files.readSymbolicLink(fx.root.resolve("srv/temper/controller")).toString()).isEqualTo("controller-" + TIP);
        try (var srv = Files.list(fx.root.resolve("srv/temper"))) {
            assertThat(srv.map(p -> p.getFileName().toString()).filter(n -> n.startsWith(".root-io")).toList()).isEmpty();
        }
    }

    /// an unmarked tree (the 12-10 installs predate the marker) is REFUSED even when its bytes are this very release
    @Test
    void anUnmarkedTreeIsRefusedEvenWhenItsBytesAreThisRelease() throws Exception {
        installed();

        var dest = fx.root.resolve(DEST);

        Files.setPosixFilePermissions(dest, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.delete(dest.resolve(".temper-install-managed"));
        Files.setPosixFilePermissions(dest, java.nio.file.attribute.PosixFilePermissions.fromString("r-xr-xr-x"));
        refusedUntouched(InstallFixture.release(InstallFixture.files()), "not ours");
    }

    /// the marker's failure input at temper-install's plan (:391, the first check a live run meets): `.temper-install-managed` is a regular file owned by the trusted
    /// uid in a tree of ours by every other rule, but its bytes are not MARKER (other bytes, MARKER plus one byte, MARKER without its newline, empty). A tree of another
    /// build is offered, so a check that let it through would replace the tree (the snapshot would differ). root-io's own compare (root-io ours_controller), which
    /// this plan check shadows end to end, is pinned by RootIoArchiveReplaceTest.aMarkerWithOtherBytesIsRefused.
    @ParameterizedTest(name = "marker bytes: {0}")
    @ValueSource(strings = {"other", "trailing", "truncated", "empty"})
    void aMarkerFileWithOtherBytesIsRefusedAndTheTreeIsUntouched(String variant) throws Exception {
        installed();

        var dest = fx.root.resolve(DEST);
        var marker = dest.resolve(".temper-install-managed");
        var mark = TemperdUnitMarkerTest.MARKER;
        var bytes = switch (variant) {
            case "other" -> "#".repeat(mark.length() - 1) + "\n";
            case "trailing" -> mark + "x";
            case "truncated" -> mark.substring(0, mark.length() - 1);
            default -> "";
        };
        var dirMode = Files.getPosixFilePermissions(dest);
        var fileMode = Files.getPosixFilePermissions(marker);

        Files.setPosixFilePermissions(dest, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(marker, java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));
        Files.writeString(marker, bytes);
        Files.setPosixFilePermissions(marker, fileMode);
        Files.setPosixFilePermissions(dest, dirMode);
        assertThat(Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)).isTrue();
        assertThat(Files.readString(marker)).isNotEqualTo(mark);

        var out = refusedUntouched(otherBuild(), "holding the marker: not ours");

        assertThat(out.out()).containsPattern("plan controller-dir\\s+REFUSE");
        assertThat(marker).hasContent(bytes);
        assertThat(fx.root.resolve(DEST + "/lib/a.jar")).hasContent("JAR-A");
    }

    @Test
    void aSymlinkedControllerDirIsRefused() throws Exception {
        installed();

        var dest = fx.root.resolve(DEST);
        var aside = fx.root.resolve("srv/temper/controller-" + InstallFixture.OLD_TIP);

        // a directory's own write bit is needed to rename it (its `..` entry; ZFS asks it even within one parent: g2 met EACCES), then a-w again as root-io left it
        Files.setPosixFilePermissions(dest, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.move(dest, aside);
        Files.setPosixFilePermissions(aside, java.nio.file.attribute.PosixFilePermissions.fromString("r-xr-xr-x"));
        Files.createSymbolicLink(dest, Path.of("controller-" + InstallFixture.OLD_TIP));
        refusedUntouched(otherBuild(), "symlink");
        assertThat(Files.isSymbolicLink(dest)).isTrue();
    }

    @Test
    void aGroupWritableControllerDirIsRefused() throws Exception {
        installed();
        Files.setPosixFilePermissions(fx.root.resolve(DEST), java.nio.file.attribute.PosixFilePermissions.fromString("rwxrwxr-x"));

        var release = otherBuild();
        var zip = fx.publish(release.zip(), release.sha());
        var out = fx.controller(zip, release.sha(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(out.out()).contains("group/other-writable");
        assertThat(fx.root.resolve(DEST + "/lib/a.jar")).hasContent("JAR-A");
    }

    /// the link rule's failure inputs: a link whose target is not a bare controller-<40 hex> name is not ours, REFUSED before the directory step writes anything
    @ParameterizedTest(name = "link -> {0}")
    @ValueSource(strings = {"/tmp", "controller-abc", "/srv/temper/controller-0123456789abcdef0123456789abcdef01234567", "../temper/controller-0123456789abcdef0123456789abcdef01234567"})
    void aLinkThatIsNotOursIsRefusedBeforeAnyWrite(String target) throws Exception {
        var link = fx.root.resolve("srv/temper/controller");

        Files.createDirectories(link.getParent());
        fx.tighten();
        Files.createSymbolicLink(link, Path.of(target));

        var out = refusedUntouched(InstallFixture.release(InstallFixture.files()), "not ours");

        assertThat(out.out()).containsPattern("plan controller-link\\s+REFUSE");
        assertThat(fx.root.resolve(DEST)).doesNotExist();
        assertThat(Files.readSymbolicLink(link).toString()).isEqualTo(target);
    }

    @Test
    void anOursLinkToAnotherTipIsMoved() throws Exception {
        var link = fx.root.resolve("srv/temper/controller");

        Files.createDirectories(link.getParent());
        fx.tighten();
        Files.createSymbolicLink(link, Path.of("controller-" + InstallFixture.OLD_TIP));
        installed();
        assertThat(Files.readSymbolicLink(link).toString()).isEqualTo("controller-" + TIP);
        assertThat(Files.exists(link, LinkOption.NOFOLLOW_LINKS)).isTrue();
    }
}
