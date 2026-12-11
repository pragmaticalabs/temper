package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.TarFixture;
import org.pragmatica.temper.v2.ops.TarFixture.E;

import static org.assertj.core.api.Assertions.assertThat;

/// #330: `root-io install-tarball --digest ALGO:HEX DEST` unpacks a vendor .tar.gz (Apache Maven, Azul Zulu) into the NEW directory
/// `/usr/local/lib/temper-tools/<apache-maven-X|zulu...>`, only when the digest matches and every entry is a directory, a regular file or a RELATIVE symlink
/// that stays inside the tree. The JDK's tarball holds 205 symlinks (legal/), so unlike install-archive's zip a symlink is accepted, under that rule. Every refusal leaves
/// the tools directory empty. The tarballs are fabricated with python3's tarfile (the JDK has no tar writer).
class RootIoTarballTest {
    static final int OK = 0;
    static final int REFUSE = 12;
    static final String NAME = "apache-maven-3.9.12";
    static final String DEST = "/usr/local/lib/temper-tools/" + NAME;

    @TempDir
    Path tmp;

    RootIoFixture fx;
    Path tools;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
        for (var p : List.of("usr", "usr/local", "usr/local/lib")) {
            RootIoFixture.dir(fx.root.resolve(p), "rwxr-xr-x");
        }
        tools = RootIoFixture.dir(fx.root.resolve("usr/local/lib/temper-tools"), "rwxr-xr-x");
    }

    @AfterEach
    void makeWritable() throws IOException {
        try (var all = Files.walk(tmp)) {
            for (var p : all.filter(Files::isDirectory).toList()) {
                if (!Files.isSymbolicLink(p)) {
                    Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
                }
            }
        }
    }

    private RootIoFixture.Out install(byte[] archive, String digest, String dest) throws Exception {
        return fx.call().stdinBytes(archive).run("install-tarball", "--digest", digest, dest);
    }

    private void assertNothingInstalled() throws Exception {
        try (var list = Files.list(tools)) {
            assertThat(list.map(p -> p.getFileName().toString()).toList()).as("<<the tools directory holds nothing: no tool directory, no temporary directory>>").isEmpty();
        }
    }

    private static E[] mavenWith(E... more) {
        var all = new ArrayList<E>(List.of(E.file(NAME + "/README.txt", "R"), E.exec(NAME + "/bin/mvn", "#!/bin/sh\n"), E.file(NAME + "/lib/a.jar", "JAR")));

        all.addAll(List.of(more));

        return all.toArray(E[]::new);
    }

    @Test
    void aTarballWithTheRightSha512IsUnpackedReadOnlyWithItsRelativeSymlinkAndTheExecutableStaysExecutable() throws Exception {
        var archive = TarFixture.tarGz(mavenWith(E.link(NAME + "/lib/b.jar", "a.jar"), E.link(NAME + "/legal/x/LICENSE", "../y/LICENSE"), E.file(NAME + "/legal/y/LICENSE", "L")));
        var out = install(archive, TarFixture.digest("SHA-512", archive), DEST);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);

        var dest = tools.resolve(NAME);

        assertThat(dest.resolve("lib/a.jar")).hasContent("JAR");
        assertThat(Files.readSymbolicLink(dest.resolve("lib/b.jar"))).hasToString("a.jar");
        assertThat(dest.resolve("legal/x/LICENSE")).as("<<the link resolves inside the tree>>").hasContent("L");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dest.resolve("bin/mvn"), LinkOption.NOFOLLOW_LINKS))).isEqualTo("r-xr-xr-x");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dest.resolve("lib/a.jar")))).isEqualTo("r--r--r--");
    }

    @Test
    void aSha256DigestIsAcceptedToo() throws Exception {
        var archive = TarFixture.tarGz(mavenWith());

        assertThat(install(archive, TarFixture.digest("SHA-256", archive), DEST).rc()).isEqualTo(OK);
    }

    @Test
    void aDigestThatIsNotTheArchivesIsRefusedBeforeAnythingIsUnpacked() throws Exception {
        var archive = TarFixture.tarGz(mavenWith());
        var out = install(archive, "sha512:" + "0".repeat(128), DEST);

        assertThat(out.rc()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("sha512 of the archive");
        assertNothingInstalled();
    }

    @Test
    void aDestinationOutsideTheToolsRootOrOfAnotherNameIsRefused() throws Exception {
        var archive = TarFixture.tarGz(mavenWith());

        for (var dest : List.of("/usr/local/lib/evil", "/usr/local/lib/temper-tools/other-3.9", "/usr/local/lib/temper-tools/" + NAME + "/x", "/srv/temper/" + NAME)) {
            assertThat(install(archive, TarFixture.digest("SHA-512", archive), dest).rc()).as(dest).isEqualTo(REFUSE);
        }
        assertNothingInstalled();
    }

    @Test
    void anAbsoluteOrEscapingSymlinkIsRefusedWhole() throws Exception {
        for (var bad : List.of(E.link(NAME + "/lib/l", "/etc/passwd"), E.link(NAME + "/lib/l", "../../../etc"), E.link(NAME + "/l", "../outside"))) {
            var archive = TarFixture.tarGz(mavenWith(bad));
            var out = install(archive, TarFixture.digest("SHA-512", archive), DEST);

            assertThat(out.rc()).as(bad + out.err()).isEqualTo(REFUSE);
            assertNothingInstalled();
        }
    }

    @Test
    void aHardLinkAFifoAnEntryOutsideTheTopDirectoryAndADotDotNameAreRefused() throws Exception {
        for (var bad : List.of(E.hard(NAME + "/h", NAME + "/lib/a.jar"), E.fifo(NAME + "/p"), E.file("other/x", "x"), E.file(NAME + "/../x", "x"), E.file("/abs", "x"))) {
            var archive = TarFixture.tarGz(mavenWith(bad));
            var out = install(archive, TarFixture.digest("SHA-512", archive), DEST);

            assertThat(out.rc()).as(bad + out.err()).isEqualTo(REFUSE);
            assertNothingInstalled();
        }
    }

    @Test
    void anEntryBelowASymlinkIsRefused() throws Exception {
        var archive = TarFixture.tarGz(mavenWith(E.link(NAME + "/d", "lib"), E.file(NAME + "/d/x", "x")));
        var out = install(archive, TarFixture.digest("SHA-512", archive), DEST);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertNothingInstalled();
    }

    @Test
    void anExistingDestinationIsNeverReplaced() throws Exception {
        var archive = TarFixture.tarGz(mavenWith());

        assertThat(install(archive, TarFixture.digest("SHA-512", archive), DEST).rc()).isEqualTo(OK);
        var again = install(archive, TarFixture.digest("SHA-512", archive), DEST);

        assertThat(again.rc()).isEqualTo(REFUSE);
        assertThat(again.err()).contains("exists");
    }

    @Test
    void thePlanModeRefusesItAsAWriteVerb() throws Exception {
        var archive = TarFixture.tarGz(mavenWith());
        var out = fx.call().stdinBytes(archive).run("--plan", "install-tarball", "--digest", TarFixture.digest("SHA-512", archive), DEST);

        assertThat(out.rc()).isEqualTo(12);
        assertNothingInstalled();
    }
}
