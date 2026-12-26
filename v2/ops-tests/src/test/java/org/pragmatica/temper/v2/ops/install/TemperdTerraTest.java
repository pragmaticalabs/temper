package org.pragmatica.temper.v2.ops.install;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// The invariant `temper-install temperd`'s preflight asserts about terra is exactly what temperd.service relies on (C-V2-TIERS, CTO 2026-12-10):
/// `ExecStart=/bin/sh /srv/temper/controller/bin/terra` as `User=temperd` needs terra to exist, to be a regular root-owned file that nobody but root can write
/// (and no directory above it either), and to be READABLE by temperd. The exec bit is not part of it. Every case starts from a host whose controller was installed
/// by the real `temper-install controller --live` (InstallFixture.forTemperd), because the release zip carries no unix modes and install-archive writes 0444.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class TemperdTerraTest {
    static final int REFUSED = 3;

    @TempDir
    Path work;

    private static void chmod(Path p, String perms) throws IOException {
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(perms));
    }

    private InstallFixture.Out refused(InstallFixture fx, String reason) throws Exception {
        var before = fx.hostSnapshotAsIs();
        var out = fx.temperdAsIs(true);

        assertThat(out.rc()).as("<<REFUSED, nothing written>> " + out.out()).isEqualTo(REFUSED);
        assertThat(out.out()).as("<<names the reason>>").contains(reason);
        assertThat(fx.hostSnapshotAsIs()).isEqualTo(before);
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
    @ValueSource(strings = {"r--------", "r--r-----"})
    void aTerraTemperdCannotReadIsRefused(String perms) throws Exception {
        var fx = InstallFixture.forTemperd(work);

        chmod(fx.terra(), perms);
        refused(fx, "not readable by temperd");
    }

    @Test
    void aDirectoryAboveTerraTemperdCannotSearchIsRefused() throws Exception {
        var fx = InstallFixture.forTemperd(work);

        chmod(fx.terra().getParent().getParent(), "r-xr-x---");
        refused(fx, "not searchable by temperd");
    }

    /// T is 40 lowercase hex and nothing else: `$` would let a trailing newline through. Every subcommand that takes --tip uses the one argument type.
    @ParameterizedTest(name = "{0} --tip <TIP>\\n")
    @ValueSource(strings = {"controller", "terms", "temperd"})
    void aTipWithATrailingNewlineIsAUsageErrorForEverySubcommand(String subcommand) throws Exception {
        var fx = InstallFixture.forTemperd(work);
        var tip = InstallFixture.TIP + "\n";
        var out = switch (subcommand) {
            case "controller" -> fx.controllerAs(tip, "/srv/temper/incoming/" + InstallFixture.TIP + "/x.zip", "0".repeat(64));
            case "terms" -> fx.terms(tip);
            default -> fx.temperdAsIs(false, tip);
        };

        assertThat(out.rc()).as(out.out()).isEqualTo(2);
        assertThat(out.out()).contains("40 lowercase hex");
    }

    private Path tree(InstallFixture fx) {
        return fx.root.resolve("srv/temper/controller-" + InstallFixture.TIP);
    }

    /// What terra runs is the WHOLE controller tree (lib/*.jar, application/*), so nobody but root may change any entry of it (CTO 2026-12-10, F2). Real modes: root-io's walk refuses first.
    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({"lib/a.jar,r--rw-r--", "lib/b.jar,r--r--rw-", "lib,r-xrwxr-x", "lib,r-xr-xrwx", "application,r-xrwxr-x", "application/blueprint.toml,r--rw-r--",
                ".terra-distribution,r--r--rw-", "SHA256SUMS,r--rw-r--"})
    void anEntryOfTheTreeThatGroupOrOthersCanWriteIsRefused(String entry, String perms) throws Exception {
        var fx = InstallFixture.forTemperd(work);

        chmod(tree(fx).resolve(entry), perms);
        refused(fx, "group/other-writable");
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({"lib/a.jar,r--------", "lib/b.jar,r--r-----", "application/blueprint.toml,r--r-----", "SHA256SUMS,r--------"})
    void aFileOfTheTreeTemperdCannotReadIsRefused(String entry, String perms) throws Exception {
        var fx = InstallFixture.forTemperd(work);

        chmod(tree(fx).resolve(entry), perms);
        refused(fx, "not readable by temperd");
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({"lib,r-xr-x---", "application,r-xr-x---"})
    void aDirectoryOfTheTreeTemperdCannotSearchIsRefused(String entry, String perms) throws Exception {
        var fx = InstallFixture.forTemperd(work);

        chmod(tree(fx).resolve(entry), perms);
        refused(fx, "not searchable by temperd");
    }

    /// no link anywhere inside the tree: terra would follow it out of the root-owned tree
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"lib/c.jar,a.jar", "ext,lib", "application/x.toml,/etc/passwd"})
    void aSymlinkInsideTheTreeIsRefused(String link, String target) throws Exception {
        var fx = InstallFixture.forTemperd(work);
        var at = tree(fx).resolve(link);
        var parent = at.getParent();

        chmod(parent, "rwxr-xr-x");
        Files.createSymbolicLink(at, Path.of(target));
        chmod(parent, "r-xr-xr-x");
        refused(fx, "symlink");
    }

    private static void relink(InstallFixture fx, String target) throws Exception {
        var link = fx.root.resolve("srv/temper/controller");

        Files.delete(link);
        // `ln -s`, not Files.createSymbolicLink: a java.nio Path drops a trailing slash, and the target must keep every spelling
        var ln = HermeticProcess.start(new ProcessBuilder("ln", "-s", "--", target, link.toString()).redirectErrorStream(true));

        assertThat(ln.waitFor()).as(new String(ln.getInputStream().readAllBytes())).isZero();
    }

    /// the link must name exactly `controller-<TIP>`, the bare relative name `temper-install controller` writes: another tree, a path, any other spelling of the same tree
    @ParameterizedTest(name = "link -> {0}")
    @ValueSource(strings = {"../../etc", "controller-fedcba9876543210fedcba9876543210fedcba98", "/srv/temper/controller-" + InstallFixture.TIP,
                            "./controller-" + InstallFixture.TIP, "../temper/controller-" + InstallFixture.TIP, "controller-" + InstallFixture.TIP + "/",
                            "x/../controller-" + InstallFixture.TIP, "controller-" + InstallFixture.TIP + "\n"})
    void aLinkThatIsNotExactlyTheTipsTreeIsRefused(String target) throws Exception {
        var fx = InstallFixture.forTemperd(work);

        Files.createDirectory(fx.root.resolve("srv/temper/controller-" + InstallFixture.OLD_TIP));
        relink(fx, target);
        refused(fx, "names");
    }

    @Test
    void aTipOtherThanTheLinksTreeIsRefused() throws Exception {
        var fx = InstallFixture.forTemperd(work);
        var before = fx.hostSnapshotAsIs();
        var out = fx.temperdAsIs(true, InstallFixture.OLD_TIP);

        assertThat(out.rc()).as(out.out()).isEqualTo(REFUSED);
        assertThat(out.out()).contains("names").contains("controller-" + InstallFixture.OLD_TIP);
        assertThat(fx.hostSnapshotAsIs()).isEqualTo(before);
    }

    @ParameterizedTest(name = "--tip {0}")
    @ValueSource(strings = {"x/../y", "0123456789ABCDEF0123456789ABCDEF01234567", "0123456789abcdef", "", InstallFixture.TIP + "\n"})
    void aTipThatIsNotFortyLowerCaseHexIsAUsageErrorBeforeAnyRead(String tip) throws Exception {
        var fx = InstallFixture.forTemperd(work);
        var out = fx.temperdAsIs(false, tip);

        assertThat(out.rc()).as(out.out()).isEqualTo(2);
    }

    @Test
    void noTipIsAUsageError() throws Exception {
        var fx = InstallFixture.forTemperd(work);
        var out = fx.run(java.util.List.of("temperd", "--java-home", InstallFixture.JAVA_HOME));

        assertThat(out.rc()).as(out.out()).isEqualTo(2);
    }

    /// the tree the link names is itself a link: root-io's walk refuses a link at any component
    @Test
    void aLinkToALinkIsRefused() throws Exception {
        var fx = InstallFixture.forTemperd(work);
        var old = fx.root.resolve("srv/temper/controller-" + InstallFixture.OLD_TIP);

        Files.createSymbolicLink(old, Path.of("controller-" + InstallFixture.TIP));
        relink(fx, "controller-" + InstallFixture.OLD_TIP);

        var out = fx.temperdAsIs(true, InstallFixture.OLD_TIP);

        assertThat(out.rc()).as(out.out()).isEqualTo(REFUSED);
        assertThat(out.out()).contains("symlink");
    }

    /// the directory that holds the link, not only the one above terra: /srv/temper group-writable lets another user swap the link
    @Test
    void aLinkInAGroupWritableDirectoryIsRefused() throws Exception {
        var fx = InstallFixture.forTemperd(work);

        chmod(fx.root.resolve("srv/temper"), "rwxrwxr-x");
        refused(fx, "group/other-writable");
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
                "/ group-writable,/,0775,0,group/other-writable",
                "lib jar owned by another uid,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/lib/a.jar,0444,1,owner uid",
                "application file owned by another uid,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/application/blueprint.toml,0444,1,owner uid",
                "lib directory owned by another uid,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/lib,0555,1,owner uid",
                "lib jar group-writable,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/lib/a.jar,0464,0,group/other-writable",
                "lib jar other-writable,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/lib/a.jar,0446,0,group/other-writable",
                "lib directory group-writable,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/lib,0575,0,group/other-writable",
                "lib directory other-writable,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/lib,0557,0,group/other-writable",
                "application file other-writable,/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/application/blueprint.toml,0446,0,group/other-writable",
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
