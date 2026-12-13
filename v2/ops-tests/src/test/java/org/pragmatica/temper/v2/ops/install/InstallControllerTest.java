package org.pragmatica.temper.v2.ops.install;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper-install controller <zip> --sha256 HEX --tip TIP` (INSTALL C2, plan section 3 I6): the zip's sha256 is checked against argv and the release file, every lib jar
/// against the archive's SHA256SUMS, the archive is unpacked by root-io into `/srv/temper/controller-<TIP>` (root-owned, a-w), the installed jars are checked again,
/// and the link `/srv/temper/controller` moves LAST. Every refusal test shows the host unchanged (a snapshot of the whole fake root, link targets included).
/// Exit codes as the provisioner: 0 done, 2 usage, 3 REFUSED (nothing written), 4 FAILED (something may have been written).
class InstallControllerTest {
    static final int REFUSED = 3;
    static final int USAGE = 2;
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

    private String published(InstallFixture.Release release) throws Exception {
        return fx.publish(release.zip(), release.sha());
    }

    /// a file as root-io's trust walk accepts it whatever the host's umask: 0644
    private static void put(Path path, String content) throws Exception {
        Files.writeString(path, content);
        Files.setPosixFilePermissions(path, java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));
    }

    private InstallFixture.Out refused(String zip, String sha) throws Exception {
        var before = fx.snapshot();
        var out = fx.controller(zip, sha, "--live");

        assertThat(out.rc()).as("<<REFUSED, nothing written>> " + out.out()).isEqualTo(REFUSED);
        assertThat(fx.snapshot()).as("<<the host is byte-identical: no controller dir, no temporary name, the link unmoved>>").isEqualTo(before);
        return out;
    }

    @Test
    void aDryRunNamesTheStepsAndWritesNothing() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);
        var before = fx.snapshot();
        var out = fx.controller(zip, release.sha());

        assertThat(out.rc()).as(out.out()).isEqualTo(0);
        assertThat(out.out()).contains("plan controller-dir", "plan controller-link", "DRY");
        assertThat(fx.snapshot()).as("<<DRY writes nothing>>").isEqualTo(before);
    }

    @Test
    void aLiveRunUnpacksReadOnlyAndMovesTheLinkLast() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var out = fx.controller(published(release), release.sha(), "--live");
        var dest = fx.root.resolve(DEST);

        assertThat(out.rc()).as(out.out()).isEqualTo(0);
        assertThat(dest.resolve("lib/a.jar")).hasContent("JAR-A");
        assertThat(dest.resolve("bin/terra")).hasContent("#!/bin/sh\nexit 0\n");
        assertThat(fx.mode(dest.resolve("lib/a.jar"))).as("<<root-owned and a-w>>").isEqualTo("r--r--r--");
        assertThat(fx.mode(dest)).isEqualTo("r-xr-xr-x");
        assertThat(Files.getAttribute(dest.resolve("lib/a.jar"), "unix:uid").toString()).isEqualTo(fx.uid);
        assertThat(Files.readSymbolicLink(fx.root.resolve("srv/temper/controller")).toString()).as("<<the link names the new directory>>").isEqualTo("controller-" + TIP);
        assertThat(out.out().indexOf("act  controller-dir")).as("<<the directory is made first>>").isNotNegative().isLessThan(out.out().indexOf("act  controller-link"));
    }

    @Test
    void aFailedUnpackLeavesTheLinkWhereItWasAndIsAFailureNotARefusal() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);

        InstallFixture.dir(fx.root.resolve("srv/temper/controller-" + InstallFixture.OLD_TIP));
        Files.createSymbolicLink(fx.root.resolve("srv/temper/controller"), Path.of("controller-" + InstallFixture.OLD_TIP));
        fx.wrapRootIo("""
                for a in "$@"; do [ "$a" = install-archive ] && { echo "FAIL: install-archive: no space left (test hook)" >&2; exit 13; }; done
                exec "$(dirname "$0")/root-io.real" "$@"
                """);

        var out = fx.controller(zip, release.sha(), "--live");

        assertThat(out.rc()).as("<<FAILED: the first write was tried>> " + out.out()).isEqualTo(4);
        assertThat(Files.readSymbolicLink(fx.root.resolve("srv/temper/controller")).toString()).as("<<the link moves last: it did not move>>")
                                                                                              .isEqualTo("controller-" + InstallFixture.OLD_TIP);
    }

    @Test
    void aJarThatDoesNotReadBackAsTheSumsSayIsAFailureAndTheLinkStays() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);

        InstallFixture.dir(fx.root.resolve("srv/temper/controller-" + InstallFixture.OLD_TIP));
        Files.createSymbolicLink(fx.root.resolve("srv/temper/controller"), Path.of("controller-" + InstallFixture.OLD_TIP));
        // the unpack succeeds, and then a jar of the new directory changes under it (a bad write, a disk fault)
        fx.wrapRootIo("""
                root=/; prev=""; hit=0
                for a in "$@"; do [ "$prev" = --root ] && root=$a; [ "$a" = install-archive ] && hit=1; prev=$a; done
                "$(dirname "$0")/root-io.real" "$@"; rc=$?
                if [ $hit = 1 ] && [ $rc = 0 ]; then d="$root/srv/temper/controller-%s/lib"; chmod u+w "$d" "$d/a.jar"; echo TAMPER > "$d/a.jar"; fi
                exit $rc
                """.formatted(TIP));

        var out = fx.controller(zip, release.sha(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(4);
        assertThat(out.out()).contains("lib/a.jar").contains("link was NOT moved");
        assertThat(Files.readSymbolicLink(fx.root.resolve("srv/temper/controller")).toString()).isEqualTo("controller-" + InstallFixture.OLD_TIP);
    }

    @Test
    void aSecondRunSkipsTheDirectoryAndKeepsTheLink() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);

        assertThat(fx.controller(zip, release.sha(), "--live").rc()).isEqualTo(0);

        var before = fx.snapshot();
        var out = fx.controller(zip, release.sha(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(0);
        assertThat(out.out()).contains("skip controller-dir");
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @Test
    void oneFlippedByteOfTheZipIsRefusedAndTheLinkStays() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var flipped = release.zip().clone();

        flipped[flipped.length / 2] ^= 1;

        var zip = fx.publish(flipped, release.sha());
        var old = InstallFixture.dir(fx.root.resolve("srv/temper/controller-" + InstallFixture.OLD_TIP));

        Files.createSymbolicLink(fx.root.resolve("srv/temper/controller"), Path.of("controller-" + InstallFixture.OLD_TIP));
        assertThat(old).isDirectory();

        var out = refused(zip, release.sha());

        assertThat(out.out()).as("<<it is the sha that refuses>>").contains("sha256");
        assertThat(Files.readSymbolicLink(fx.root.resolve("srv/temper/controller")).toString()).isEqualTo("controller-" + InstallFixture.OLD_TIP);
    }

    @Test
    void aZipThatTheReleaseFileDoesNotNameIsRefused() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = fx.publish(release.zip(), "0".repeat(64));  // the release file says another sha; argv and the zip agree

        assertThat(refused(zip, release.sha()).out()).contains("RELEASE-" + TIP);
    }

    @Test
    void aMissingReleaseFileIsRefused() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);

        Files.delete(fx.root.resolve("srv/temper/incoming/" + TIP + "/RELEASE-" + TIP + ".sha256"));
        assertThat(refused(zip, release.sha()).out()).contains("RELEASE-" + TIP);
    }

    @Test
    void aLibJarThatDiffersFromTheArchiveSumsIsRefusedBeforeAnythingIsWritten() throws Exception {
        var files = InstallFixture.files();

        files.put("lib/a.jar", "JAR-A-TAMPERED");  // SHA256SUMS still holds the hash of JAR-A
        var release = InstallFixture.release(files);

        assertThat(refused(published(release), release.sha()).out()).contains("lib/a.jar");
    }

    @Test
    void aLibJarTheSumsDoNotListIsRefused() throws Exception {
        var files = InstallFixture.files();

        files.put("lib/extra.jar", "EXTRA");
        var release = InstallFixture.release(files);

        assertThat(refused(published(release), release.sha()).out()).contains("lib/extra.jar");
    }

    @Test
    void aListedJarThatTheArchiveLacksIsRefused() throws Exception {
        var files = InstallFixture.files();

        files.remove("lib/b.jar");
        var release = InstallFixture.release(files);

        assertThat(refused(published(release), release.sha()).out()).contains("lib/b.jar");
    }

    @Test
    void anArchiveWithoutSumsIsRefused() throws Exception {
        var files = InstallFixture.files();

        files.remove("SHA256SUMS");
        var release = InstallFixture.release(files);

        assertThat(refused(published(release), release.sha()).out()).contains("SHA256SUMS");
    }

    @Test
    void anExistingUnmarkedDirectoryIsRefusedAndTheLinkStays() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);
        var dest = InstallFixture.dir(fx.root.resolve(DEST));

        // a half-made or altered earlier install: the sums are the release's, a jar is not
        InstallFixture.dir(dest.resolve("lib"));
        put(dest.resolve("SHA256SUMS"), InstallFixture.sums(InstallFixture.files()));
        put(dest.resolve("lib/a.jar"), "JAR-A-OTHER");
        put(dest.resolve("lib/b.jar"), "JAR-B");

        assertThat(refused(zip, release.sha()).out()).as("<<no marker: not ours, whatever its bytes>>").contains(".temper-install-managed", "not ours");
        assertThat(Files.exists(fx.root.resolve("srv/temper/controller"), java.nio.file.LinkOption.NOFOLLOW_LINKS)).as("<<no link was made>>").isFalse();
    }

    @Test
    void aControllerThatIsARealDirectoryIsRefusedBeforeAnythingIsWritten() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);

        InstallFixture.dir(fx.root.resolve("srv/temper/controller"));
        assertThat(refused(zip, release.sha()).out()).contains("controller");
        assertThat(fx.root.resolve(DEST)).as("<<the directory step did not run either>>").doesNotExist();
    }

    @Test
    void anArgvShaOfTheWrongShapeOrAnotherZipIsRefusedOrUsage() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);
        var before = fx.snapshot();

        assertThat(fx.controller(zip, "abc", "--live").rc()).as("<<not 64 hex>>").isEqualTo(USAGE);
        assertThat(fx.controllerAs("abc", zip, release.sha(), "--live").rc()).as("<<not 40 hex>>").isEqualTo(USAGE);
        assertThat(fx.controller(zip, "1".repeat(64), "--live").rc()).as("<<another zip's sha>>").isEqualTo(REFUSED);
        assertThat(fx.run(List.of("controller", zip, "--tip", TIP)).rc()).as("<<no --sha256>>").isEqualTo(USAGE);
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"relative/temperd-terra.zip", "/srv/temper/incoming/../incoming/" + TIP + "/temperd-terra.zip"})
    void aZipPathThatIsNotAPlainAbsolutePathIsUsage(String zip) throws Exception {
        var release = InstallFixture.release(InstallFixture.files());

        published(release);
        assertThat(fx.controller(zip, release.sha(), "--live").rc()).isEqualTo(USAGE);
    }

    @Test
    void theZipMustBeReadThroughRootIoTheTrustWalkRefusesAnArchiveBeneathAWritableDirectory() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);

        java.nio.file.Files.setPosixFilePermissions(fx.root.resolve("srv/temper/incoming"), java.nio.file.attribute.PosixFilePermissions.fromString("rwxrwxrwx"));
        assertThat(fx.controller(zip, release.sha(), "--live").rc()).as("<<a world-writable parent: root-io's trust walk>>").isEqualTo(REFUSED);
        assertThat(fx.root.resolve(DEST)).doesNotExist();
    }

    // ---- C-V269-R1 F2: the installed tree equals the archive, every file, byte for byte, and holds nothing else ----------------------------------

    private static void writable(Path path) throws Exception {
        Files.setPosixFilePermissions(path, java.nio.file.attribute.PosixFilePermissions.fromString(Files.isDirectory(path) ? "rwxr-xr-x" : "rw-r--r--"));
    }

    /// An install made live, then the link pointed at an older release, so "the link moved" is visible: returns the zip path and the release.
    private String installedWithTheLinkElsewhere(InstallFixture.Release release) throws Exception {
        var zip = published(release);

        assertThat(fx.controller(zip, release.sha(), "--live").rc()).isEqualTo(0);
        InstallFixture.dir(fx.root.resolve("srv/temper/controller-" + InstallFixture.OLD_TIP));
        Files.delete(fx.root.resolve("srv/temper/controller"));
        Files.createSymbolicLink(fx.root.resolve("srv/temper/controller"), Path.of("controller-" + InstallFixture.OLD_TIP));
        return zip;
    }

    /// amendment 1 (CTO 2026-12-13): a tree temper-install made (it holds the marker) that is not this build is OURS, so it is REPLACED whole, never refused for its bytes.
    private InstallFixture.Out replaced(String zip, String sha, String reason) throws Exception {
        var out = fx.controller(zip, sha, "--live");
        var dest = fx.root.resolve(DEST);

        assertThat(out.rc()).as("<<ours: replaced>> " + out.out()).isEqualTo(0);
        assertThat(out.out()).containsPattern("plan controller-dir\\s+DO\\s+replace").as("<<the plan names why>>").contains(reason);
        for (var e : InstallFixture.files().entrySet()) {
            assertThat(dest.resolve(e.getKey())).as("<<the new tree, byte for byte>>").hasContent(e.getValue());
        }
        try (var top = Files.list(dest)) {
            assertThat(top.map(p -> p.getFileName().toString()).sorted().toList()).as("<<nothing but the archive and the marker>>")
                .containsExactly(".temper-install-managed", ".terra-distribution", "SHA256SUMS", "application", "bin", "lib");
        }
        try (var srv = Files.list(fx.root.resolve("srv/temper"))) {
            assertThat(srv.map(p -> p.getFileName().toString()).filter(n -> n.startsWith(".root-io")).toList()).as("<<no staged or replaced tree is left>>").isEmpty();
        }
        assertThat(Files.readSymbolicLink(fx.root.resolve("srv/temper/controller")).toString()).isEqualTo("controller-" + TIP);
        return out;
    }

    private void assertLinkStaysOnOld() throws Exception {
        assertThat(Files.readSymbolicLink(fx.root.resolve("srv/temper/controller")).toString()).as("<<the link did not move>>").isEqualTo("controller-" + InstallFixture.OLD_TIP);
    }

    @Test
    void oneByteChangedUnderApplicationIsReplaced() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = installedWithTheLinkElsewhere(release);
        var file = fx.root.resolve(DEST + "/application/blueprint.toml");

        writable(file);
        Files.writeString(file, "x = 2\n");

        replaced(zip, release.sha(), "application/blueprint.toml");
    }

    @Test
    void oneByteChangedUnderBinIsReplaced() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = installedWithTheLinkElsewhere(release);
        var file = fx.root.resolve(DEST + "/bin/terra");

        writable(file);
        Files.writeString(file, "#!/bin/sh\nexit 1\n");

        replaced(zip, release.sha(), "bin/terra");
    }

    @Test
    void anExtraFileInTheInstalledTreeIsReplaced() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = installedWithTheLinkElsewhere(release);

        writable(fx.root.resolve(DEST + "/application"));
        put(fx.root.resolve(DEST + "/application/extra.txt"), "not in the archive");

        replaced(zip, release.sha(), "application/extra.txt");
    }

    @Test
    void anExtraFileAtTheTopOfTheInstalledTreeIsReplaced() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = installedWithTheLinkElsewhere(release);

        writable(fx.root.resolve(DEST));
        put(fx.root.resolve(DEST + "/EXTRA"), "not in the archive");

        replaced(zip, release.sha(), "EXTRA");
    }

    @Test
    void aFileTheArchiveHoldsThatTheInstalledTreeLacksIsReplaced() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = installedWithTheLinkElsewhere(release);

        writable(fx.root.resolve(DEST + "/bin"));
        Files.delete(fx.root.resolve(DEST + "/bin/terra"));

        replaced(zip, release.sha(), "missing");
    }

    @Test
    void aFileOfTheInstalledTreeSwappedForASymlinkIsReplacedAndNothingIsFollowed() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = installedWithTheLinkElsewhere(release);
        var bin = fx.root.resolve(DEST + "/bin");

        writable(bin);
        Files.delete(bin.resolve("terra"));
        Files.createSymbolicLink(bin.resolve("terra"), Path.of("../application/blueprint.toml"));

        replaced(zip, release.sha(), "symlink");
        assertThat(fx.root.resolve(DEST + "/application/blueprint.toml")).as("<<the link's target was not touched>>").hasContent("x = 1\n");
    }

    @Test
    void aDirectoryOfTheInstalledTreeSwappedForASymlinkIsReplacedAndNothingIsFollowed() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = installedWithTheLinkElsewhere(release);
        var dest = fx.root.resolve(DEST);
        var aside = Files.createDirectory(tmp.resolve("aside"));

        writable(dest);
        writable(dest.resolve("application"));  // a directory moved to another parent has its `..` rewritten
        Files.move(dest.resolve("application"), aside.resolve("application"));
        Files.createSymbolicLink(dest.resolve("application"), aside.resolve("application"));

        replaced(zip, release.sha(), "symlink");
        assertThat(aside.resolve("application/blueprint.toml")).as("<<the wipe of the replaced tree never followed the link>>").hasContent("x = 1\n");
    }

    /// root-io is wrapped so that, right after a successful install-archive, `action` (shell, with $d = the new directory) changes the tree under it.
    private void tamperAfterUnpack(String action) throws Exception {
        fx.wrapRootIo("""
                root=/; prev=""; hit=0
                for a in "$@"; do [ "$prev" = --root ] && root=$a; [ "$a" = install-archive ] && hit=1; prev=$a; done
                "$(dirname "$0")/root-io.real" "$@"; rc=$?
                if [ $hit = 1 ] && [ $rc = 0 ]; then d="$root/srv/temper/controller-%s"; %s; fi
                exit $rc
                """.formatted(TIP, action));
    }

    @Test
    void aChangedByteUnderApplicationAfterTheUnpackIsAFailureAndTheLinkStays() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);

        InstallFixture.dir(fx.root.resolve("srv/temper/controller-" + InstallFixture.OLD_TIP));
        Files.createSymbolicLink(fx.root.resolve("srv/temper/controller"), Path.of("controller-" + InstallFixture.OLD_TIP));
        tamperAfterUnpack("chmod u+w \"$d/application\" \"$d/application/blueprint.toml\"; echo TAMPER > \"$d/application/blueprint.toml\"");

        var out = fx.controller(zip, release.sha(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(4);
        assertThat(out.out()).contains("application/blueprint.toml").contains("link was NOT moved");
        assertLinkStaysOnOld();
    }

    @Test
    void anExtraFileAfterTheUnpackIsAFailureAndTheLinkStays() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);

        InstallFixture.dir(fx.root.resolve("srv/temper/controller-" + InstallFixture.OLD_TIP));
        Files.createSymbolicLink(fx.root.resolve("srv/temper/controller"), Path.of("controller-" + InstallFixture.OLD_TIP));
        tamperAfterUnpack("chmod u+w \"$d/bin\"; echo EXTRA > \"$d/bin/extra\"; chmod 644 \"$d/bin/extra\"");

        var out = fx.controller(zip, release.sha(), "--live");

        assertThat(out.rc()).as(out.out()).isEqualTo(4);
        assertThat(out.out()).contains("bin/extra").contains("link was NOT moved");
        assertLinkStaysOnOld();
    }

    // ---- m2: the sha256 of the zip is compared whole -------------------------------------------------------------------------------------------

    @Test
    void aWrongShaThatSharesTheFirstEightHexWithTheRealOneIsRefusedByTheZipCheck() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var last = release.sha().charAt(63) == '0' ? '1' : '0';
        var near = release.sha().substring(0, 63) + last;
        var zip = fx.publish(release.zip(), near);  // the release file and argv agree on the near miss: only the zip's own sha can refuse

        assertThat(refused(zip, near).out()).as("<<the whole sha is compared, not a prefix>>").contains("not --sha256 " + near);
    }

    // ---- the archive-read path (state-v269 MISSING list) ------------------------------------------------------------------------------------------

    private InstallFixture.Out refusedWith(Map<String, String> files, String message) throws Exception {
        var release = InstallFixture.release(files);
        var out = refused(published(release), release.sha());

        assertThat(out.out()).contains(message);
        return out;
    }

    @Test
    void aSumsFileThatIsNotAsciiIsRefused() throws Exception {
        var files = InstallFixture.files();

        files.put("SHA256SUMS", "caf\u00e9\n");
        refusedWith(files, "SHA256SUMS is not ASCII");
    }

    @Test
    void aSumsLineOffTheFormIsRefused() throws Exception {
        var files = InstallFixture.files();

        files.put("SHA256SUMS", InstallFixture.sums(files) + "not a sums line\n");
        refusedWith(files, "is not '<sha256>  lib/<name>'");
    }

    @Test
    void aJarListedTwiceInTheSumsIsRefused() throws Exception {
        var files = InstallFixture.files();
        var once = InstallFixture.sums(files);

        files.put("SHA256SUMS", once + once.lines().findFirst().orElseThrow() + "\n");
        refusedWith(files, "lists lib/a.jar twice");
    }

    @Test
    void aSumsFileListingNoJarIsRefused() throws Exception {
        var files = InstallFixture.files();

        files.put("SHA256SUMS", "");
        refusedWith(files, "SHA256SUMS lists no jar");
    }

    @Test
    void anArchiveThatIsNotAReadableZipIsRefused() throws Exception {
        var bytes = "this is not a zip".getBytes(StandardCharsets.UTF_8);
        var out = refused(fx.publish(bytes, InstallFixture.sha(bytes)), InstallFixture.sha(bytes));

        assertThat(out.out()).contains("not a readable zip");
    }

    @Test
    void aZipThatDoesNotExistIsRefused() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());

        published(release);
        assertThat(refused("/srv/temper/incoming/" + TIP + "/other.zip", release.sha()).out()).contains("does not exist");
    }

    @Test
    void aJarThatVanishesWhileTheInstalledTreeIsReadIsReplacedAndAFailureWhenItVanishesAgain() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);

        assertThat(fx.controller(zip, release.sha(), "--live").rc()).isEqualTo(0);
        // root-io answers ABSENT (10) for a plain read of one jar: it was listed, then gone
        fx.wrapRootIo("""
                last=""; mode=0
                for a in "$@"; do last=$a; case "$a" in --list|--exists|--mode) mode=1;; esac; done
                case "$last" in */controller-%s/lib/a.jar) [ $mode = 0 ] && exit 10;; esac
                exec "$(dirname "$0")/root-io.real" "$@"
                """.formatted(TIP));

        var out = fx.controller(zip, release.sha(), "--live");

        assertThat(out.out()).as("<<the plan: ours, not readable as this build -> replace>>").containsPattern("plan controller-dir\\s+DO\\s+replace");
        assertThat(out.rc()).as("<<the read-back after the replace meets the vanish again: FAILED, the link not moved>> " + out.out()).isEqualTo(4);
        assertThat(out.out()).contains("lib/a.jar vanished while it was read");
    }

    // ---- the argv and the root (state-v269 MISSING list) --------------------------------------------------------------------------------------------

    private InstallFixture.Out script(String... args) throws Exception {
        var command = new java.util.ArrayList<String>(List.of(fx.work.resolve("ops/v2/install/temper-install").toString()));

        command.addAll(List.of(args));
        return InstallFixture.exec(command);
    }

    private String[] controllerArgs(String... more) throws Exception {
        var args = new java.util.ArrayList<String>(List.of("controller", "/srv/temper/incoming/" + TIP + "/" + InstallFixture.ZIP_NAME, "--sha256", "1".repeat(64), "--tip", TIP));

        args.addAll(List.of(more));
        return args.toArray(String[]::new);
    }

    @Test
    void noSubcommandOrAnUnknownOneIsUsage() throws Exception {
        assertThat(script().rc()).as("<<no subcommand>>").isEqualTo(USAGE);
        assertThat(script("frobnicate").rc()).as("<<unknown subcommand>>").isEqualTo(USAGE);
        assertThat(script().out()).contains("usage: temper-install");
    }

    @Test
    void aSeamAnchorWithoutASeamUidOrANonNumericUidIsUsage() throws Exception {
        var anchor = fx.work.toString();
        var tools = fx.work.resolve("tools").toString();

        var out = script(controllerArgs("--root", fx.root.toString(), "--tools", tools, "--seam-anchor", anchor));

        assertThat(out.rc()).as(out.out()).isEqualTo(USAGE);
        assertThat(out.out()).contains("--seam-anchor and --seam-uid");
        assertThat(script(controllerArgs("--root", fx.root.toString(), "--tools", tools, "--seam-anchor", anchor, "--seam-uid", "root")).rc()).isEqualTo(USAGE);
    }

    @Test
    void toolsOrASeamOnTheRealRootAreRefused() throws Exception {
        var tools = fx.work.resolve("tools").toString();
        var out = script(controllerArgs("--tools", tools));

        assertThat(out.rc()).as(out.out()).isEqualTo(REFUSED);
        assertThat(out.out()).contains("for a fake root only");
        assertThat(script(controllerArgs("--seam-anchor", fx.work.toString(), "--seam-uid", fx.uid)).out()).contains("for a fake root only");
    }

    @Test
    void aFakeRootWithoutToolsIsRefused() throws Exception {
        var out = script(controllerArgs("--root", fx.root.toString()));

        assertThat(out.rc()).as(out.out()).isEqualTo(REFUSED);
        assertThat(out.out()).contains("--root needs --tools");
    }

    @Test
    void liveOnTheRealRootNeedsRoot() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse("root".equals(System.getProperty("user.name")), "as root the real host would be read: only a non-root run proves the refusal");

        var out = script(controllerArgs("--live"));

        assertThat(out.rc()).as(out.out()).isEqualTo(REFUSED);
        assertThat(out.out()).contains("--live needs root");
    }
}
