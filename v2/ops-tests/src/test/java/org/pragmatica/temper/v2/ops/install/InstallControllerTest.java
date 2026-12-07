package org.pragmatica.temper.v2.ops.install;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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
    void anExistingDirectoryWhoseJarDiffersFromTheSumsIsRefusedAndTheLinkStays() throws Exception {
        var release = InstallFixture.release(InstallFixture.files());
        var zip = published(release);
        var dest = InstallFixture.dir(fx.root.resolve(DEST));

        // a half-made or altered earlier install: the sums are the release's, a jar is not
        InstallFixture.dir(dest.resolve("lib"));
        put(dest.resolve("SHA256SUMS"), InstallFixture.sums(InstallFixture.files()));
        put(dest.resolve("lib/a.jar"), "JAR-A-OTHER");
        put(dest.resolve("lib/b.jar"), "JAR-B");

        assertThat(refused(zip, release.sha()).out()).contains("lib/a.jar");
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
}
