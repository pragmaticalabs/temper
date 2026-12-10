package org.pragmatica.temper.v2.ops.install;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// The invariant `temper-install temperd`'s preflight asserts about terra is exactly what temperd.service relies on (C-V2-TIERS, CTO 2026-12-10):
/// `ExecStart=/bin/sh /srv/temper/controller/bin/terra` as `User=temperd` needs terra to exist, to be a regular root-owned file that nobody but root can write
/// (and no directory above it either), and to be READABLE by temperd. The exec bit is not part of it. Every case starts from a host whose controller was installed
/// by the real `temper-install controller --live` (InstallFixture.forTemperd), because the release zip carries no unix modes and install-archive writes 0444.
class TemperdTerraTest {
    static final int REFUSED = 3;

    @TempDir
    Path work;

    private static void chmod(Path p, String perms) throws IOException {
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(perms));
    }

    private InstallFixture.Out refused(InstallFixture fx, String reason) throws Exception {
        var before = fx.hostSnapshot();
        var out = fx.temperdAsIs(true);

        assertThat(out.rc()).as("<<REFUSED, nothing written>> " + out.out()).isEqualTo(REFUSED);
        assertThat(out.out()).as("<<names the reason>>").contains(reason);
        assertThat(fx.hostSnapshot()).isEqualTo(before);
        for (var m : InstallFixture.MUTATING) {
            assertThat(fx.traceText()).as("no %s", m).doesNotContain(m);
        }
        return out;
    }

    @Test
    void theControllerAsTemperInstallLeavesItPassesTemperdsPreflight() throws Exception {
        var fx = InstallFixture.forTemperd(work);

        assertThat(fx.mode(fx.terra())).as("<<the shape install-archive makes of a mode-less zip entry>>").isEqualTo("r--r--r--");
        assertThat(Files.isSymbolicLink(fx.root.resolve("srv/temper/controller"))).as("<<the unit's path is the link>>").isTrue();

        var out = fx.temperdAsIs(false);

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(out.out()).doesNotContain("REFUSE").doesNotContain("host-read test");
    }

    @Test
    void aTerraGroupWritableIsRefused() throws Exception {
        var fx = InstallFixture.forTemperd(work);

        chmod(fx.terra(), "r--rw-r--");
        refused(fx, "group/other-writable");
    }

    @Test
    void aDirectoryAboveTerraGroupWritableIsRefused() throws Exception {
        var fx = InstallFixture.forTemperd(work);

        chmod(fx.terra().getParent(), "r-xrwxr-x");
        refused(fx, "group/other-writable");
    }

    @Test
    void aTerraThatIsNotARegularFileIsRefused() throws Exception {
        var fx = InstallFixture.forTemperd(work);
        var bin = fx.terra().getParent();

        chmod(bin, "rwxr-xr-x");
        Files.delete(fx.terra());
        Files.createDirectory(fx.terra());
        chmod(fx.terra(), "r-xr-xr-x");
        chmod(bin, "r-xr-xr-x");
        refused(fx, "regular file");
    }

    @Test
    void aMissingTerraIsRefused() throws Exception {
        var fx = InstallFixture.forTemperd(work);
        var bin = fx.terra().getParent();

        chmod(bin, "rwxr-xr-x");
        Files.delete(fx.terra());
        chmod(bin, "r-xr-xr-x");
        refused(fx, "terra");
    }

    /// temperd is neither root nor in root's group, so only the other-read bit lets it read terra
    @ParameterizedTest(name = "terra {0}")
    @ValueSource(strings = {"r--------", "r--r-----", "-w-r--r--"})
    void aTerraTemperdCannotReadIsRefused(String perms) throws Exception {
        var fx = InstallFixture.forTemperd(work);

        chmod(fx.terra(), perms);
        refused(fx, "not readable by temperd");
    }

    @Test
    void aDirectoryAboveTerraTemperdCannotSearchIsRefused() throws Exception {
        var fx = InstallFixture.forTemperd(work);

        chmod(fx.terra().getParent().getParent(), "r-xr-x---");
        refused(fx, "not readable by temperd");
    }

    @Test
    void aLinkThatDoesNotNameAControllerTreeIsRefused() throws Exception {
        var fx = InstallFixture.forTemperd(work);
        var link = fx.root.resolve("srv/temper/controller");

        Files.delete(link);
        Files.createSymbolicLink(link, Path.of("../../etc"));
        refused(fx, "controller-<TIP>");
    }

    /// Ownership and the write bits are root-io's walk first (it refuses before it answers); a build that is not root cannot make a foreign-owned file. These cases put the
    /// answer root-io gives for `read --mode` in the script's hands directly, so the script's own comparison is what is asserted.
    @ParameterizedTest(name = "{0}")
    @CsvSource({"terra owned by another uid,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/bin/terra,0444,1,owner uid",
                "terra group-writable,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/bin/terra,0464,0,group/other-writable",
                "terra other-writable,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/bin/terra,0446,0,group/other-writable",
                "parent group-writable,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/bin,0575,0,group/other-writable",
                "tree root group-writable,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567,0575,0,group/other-writable",
                "/srv/temper other-writable,/srv/temper,0757,0,group/other-writable",
                "/srv other-writable,/srv,0757,0,group/other-writable",
                "a parent owned by another uid,/srv/temper,0755,1,owner uid"})
    void theScriptsOwnComparisonRefusesWhatRootIoReports(String name, String path, String mode, int uidOffset, String reason) throws Exception {
        var fx = InstallFixture.forTemperd(work);
        var uid = Long.parseLong(fx.uid) + uidOffset;

        fx.wrapRootIo("""
                for a; do last=$a; done
                case " $* " in *" read --mode "*) [ "$last" = "%s" ] && { echo "%s %d"; exit 0; };; esac
                exec "$(dirname "$0")/root-io.real" "$@"
                """.formatted(path, mode, uid));
        refused(fx, reason);
    }
}
