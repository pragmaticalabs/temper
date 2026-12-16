package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.provision.TerraFixture;

import static org.assertj.core.api.Assertions.assertThat;

/// #361 b: `root-io install-terra --pin SHA40 --digest sha256:HEX --tar PATH DEST`, and its read verb `terra-sha256`. DEST is /srv/temper/m2-seed-terra-<pin12> and PATH
/// /srv/temper/incoming/terra-<pin12>.tar, nothing else; the tar's digest, SOURCE-SHA and every jar against SHA256SUMS are checked before DEST has its name, and an existing DEST is never replaced.
class RootIoTerraTest {
    static final int OK = 0;
    static final int REFUSE = 12;
    static final String PIN = TerraFixture.PIN;
    static final String P12 = PIN.substring(0, 12);
    static final String TAR = "/srv/temper/incoming/terra-" + P12 + ".tar";
    static final String DEST = "/srv/temper/m2-seed-terra-" + P12;

    @TempDir
    Path tmp;

    RootIoFixture fx;
    Path temper;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
        RootIoFixture.dir(fx.root.resolve("srv"), "rwxr-xr-x");
        temper = RootIoFixture.dir(fx.root.resolve("srv/temper"), "rwxr-xr-x");
        RootIoFixture.dir(fx.root.resolve("srv/temper/incoming"), "rwxr-xr-x");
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

    private String stage(byte[] tar) throws Exception {
        Files.write(fx.root.resolve("srv/temper/incoming/terra-" + P12 + ".tar"), tar);
        Files.setPosixFilePermissions(fx.root.resolve("srv/temper/incoming/terra-" + P12 + ".tar"), PosixFilePermissions.fromString("rw-r--r--"));

        return TerraFixture.sha256(tar);
    }

    private RootIoFixture.Out install(String digest, String dest) throws Exception {
        return fx.call().run("install-terra", "--pin", PIN, "--digest", "sha256:" + digest, "--tar", TAR, dest);
    }

    private List<String> names() throws IOException {
        try (var list = Files.list(temper)) {
            return list.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void aGoodTarIsInstalledReadOnly() throws Exception {
        var digest = stage(TerraFixture.tar(PIN, "JAR-BYTES", "JAR-BYTES"));
        var out = install(digest, DEST);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(temper.resolve("m2-seed-terra-" + P12)))).isEqualTo("r-xr-xr-x");
        assertThat(names()).containsExactly("incoming", "m2-seed-terra-" + P12);
        assertThat(Files.readString(temper.resolve("m2-seed-terra-" + P12 + "/FROM-TAR"))).as("<<the stamp names the tar it came from>>").isEqualTo(digest + "\n");
        assertThat(fx.call().run("terra-sha256", "--pin", PIN, "--tar", TAR).out()).isEqualTo(digest + "\n");
    }

    @Test
    void aTarWhoseSha256IsNotTheStatedOneIsRefusedAndNothingIsWritten() throws Exception {
        stage(TerraFixture.tar(PIN, "JAR-BYTES", "JAR-BYTES"));

        var out = install("1".repeat(64), DEST);

        assertThat(out.rc()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("the sha256 of " + TAR).contains(", not " + "1".repeat(64));
        assertThat(names()).containsExactly("incoming");
    }

    @Test
    void aTarWithOneAlteredJarIsRefusedAndNothingIsWritten() throws Exception {
        var digest = stage(TerraFixture.tar(PIN, "ALTERED", "JAR-BYTES"));
        var out = install(digest, DEST);

        assertThat(out.rc()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("core-1.0.jar does not match SHA256SUMS");
        assertThat(names()).containsExactly("incoming");
        assertThat(fx.call().run("terra-sha256", "--pin", PIN, "--tar", TAR).rc()).as("<<the read verb refuses it too>>").isEqualTo(REFUSE);
    }

    @Test
    void aTarWhoseSourceShaIsAnotherPinIsRefused() throws Exception {
        var digest = stage(TerraFixture.tar(TerraFixture.OTHER_PIN, "JAR-BYTES", "JAR-BYTES"));
        var out = install(digest, DEST);

        assertThat(out.rc()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("SOURCE-SHA is not the pin");
        assertThat(names()).containsExactly("incoming");
    }

    @Test
    void anExistingDestIsNeverReplaced() throws Exception {
        var digest = stage(TerraFixture.tar(PIN, "JAR-BYTES", "JAR-BYTES"));

        assertThat(install(digest, DEST).rc()).isEqualTo(OK);

        var again = install(digest, DEST);

        assertThat(again.rc()).isEqualTo(REFUSE);
        assertThat(again.err()).contains("exists: install-terra never replaces");
    }

    @Test
    void anUnstampedDestIsSwappedForTheTarsDirAndKeptAside() throws Exception {
        var digest = stage(TerraFixture.tar(PIN, "JAR-BYTES", "JAR-BYTES"));
        var interim = RootIoFixture.dir(temper.resolve("m2-seed-terra-" + P12), "rwxr-xr-x");

        Files.writeString(interim.resolve("SOURCE-SHA"), "interim\n");

        var out = install(digest, DEST);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.readString(temper.resolve("m2-seed-terra-" + P12 + "/FROM-TAR"))).isEqualTo(digest + "\n");

        var aside = names().stream().filter(n -> n.startsWith("m2-seed-terra-" + P12 + ".interim-")).toList();

        assertThat(aside).hasSize(1);
        assertThat(Files.readString(temper.resolve(aside.get(0)).resolve("SOURCE-SHA"))).isEqualTo("interim\n");
        assertThat(names()).hasSize(3);
    }

    @Test
    void aDestStampedForAnotherTarIsNeverReplaced() throws Exception {
        var digest = stage(TerraFixture.tar(PIN, "JAR-BYTES", "JAR-BYTES"));
        var other = RootIoFixture.dir(temper.resolve("m2-seed-terra-" + P12), "rwxr-xr-x");

        Files.writeString(other.resolve("FROM-TAR"), "0".repeat(64) + "\n");
        Files.setPosixFilePermissions(other.resolve("FROM-TAR"), PosixFilePermissions.fromString("r--r--r--"));  // a stamp the trust walk accepts: the refusal under test is the NAME of the tar

        var out = install(digest, DEST);

        assertThat(out.rc()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("names another tar");
        assertThat(names()).containsExactly("incoming", "m2-seed-terra-" + P12);
    }

    @Test
    void aDestOrTarOffThePatternIsRefusedBeforeAnythingIsRead() throws Exception {
        var digest = stage(TerraFixture.tar(PIN, "JAR-BYTES", "JAR-BYTES"));

        assertThat(install(digest, "/srv/temper/m2-seed-terra-" + "f".repeat(12)).rc()).as("<<another pin12 than the pin's>>").isEqualTo(REFUSE);
        assertThat(install(digest, "/srv/temper/elsewhere").rc()).isEqualTo(REFUSE);
        assertThat(install(digest, "/usr/local/lib/m2-seed-terra-" + P12).rc()).isEqualTo(REFUSE);
        assertThat(fx.call().run("install-terra", "--pin", PIN, "--digest", "sha256:" + digest, "--tar", "/srv/temper/incoming/other.tar", DEST).rc()).isEqualTo(REFUSE);
        assertThat(names()).containsExactly("incoming");
    }

    @Test
    void planModeRunsTheReadVerbsAndRefusesTheWriteVerb() throws Exception {
        var digest = stage(TerraFixture.tar(PIN, "JAR-BYTES", "JAR-BYTES"));

        assertThat(fx.call().run("--plan", "terra-sha256", "--pin", PIN, "--tar", TAR).rc()).isEqualTo(OK);

        var write = fx.call().run("--plan", "install-terra", "--pin", PIN, "--digest", "sha256:" + digest, "--tar", TAR, DEST);

        assertThat(write.rc()).isEqualTo(REFUSE);
        assertThat(write.err()).contains("plan mode refuses install-terra");
        assertThat(names()).containsExactly("incoming");
    }

    /// C-383d: a component may start with `_` or `.` (Maven writes `_remote.repositories` beside every artifact); the rule is [A-Za-z0-9._-]+, never `.`, `..` or a leading `-`.
    @Test
    void aLeadingUnderscoreOrDotComponentIsAccepted() throws Exception {
        var digest = stage(TerraFixture.tar(PIN, "JAR-BYTES", "JAR-BYTES", "org/pragmatica-lite/core/1.0/_remote.repositories", "core-1.0.jar>central=\n", "org/pragmatica-lite/core/1.0/.meta", "k=v\n"));
        var out = install(digest, DEST);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.readString(temper.resolve("m2-seed-terra-" + P12 + "/org/pragmatica-lite/core/1.0/_remote.repositories"))).contains("central");
        assertThat(Files.exists(temper.resolve("m2-seed-terra-" + P12 + "/org/pragmatica-lite/core/1.0/.meta"))).isTrue();
    }

    /// The release's own tar (rework rule 5: #383 passed review without meeting its real input). It sits on the build host only: the test runs where
    /// -Dterra.real.tar or the default path names an existing file (bigboy, as aether), and is skipped elsewhere.
    @Test
    void theRealReleaseTarPassesTheTarCheck() throws Exception {
        var real = Path.of(System.getProperty("terra.real.tar", "/home/aether/work/release/c3a28a663883a629327f82077c9c2c6ce8eff584/terra-96f7df9ae661.tar"));

        Assumptions.assumeTrue(Files.isRegularFile(real), "no real terra tar at " + real);

        var target = fx.root.resolve("srv/temper/incoming/terra-" + P12 + ".tar");

        Files.copy(real, target);
        Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rw-r--r--"));

        var out = fx.call().run("terra-sha256", "--pin", "96f7df9ae661d0235019338aae47fb5f48b4d521", "--tar", TAR);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(out.out()).isEqualTo(TerraFixture.sha256(Files.readAllBytes(real)) + "\n");
    }

    private List<String> everything() throws IOException {
        try (var all = Files.walk(fx.root)) {
            return all.map(p -> fx.root.relativize(p).toString()).sorted().toList();
        }
    }

    private static final String[][] HOSTILE = {
        {"/etc/cron.d/x", "0", ""},
        {"../../escape", "0", ""},
        {"..", "0", ""},
        {"-rf", "0", ""},
        {"org/-rf", "0", ""},
        {"ok$bad", "0", ""},
        {"ok\n", "0", ""},
        {"org/ok$bad/x", "0", ""},
        {"a//b", "0", ""},
        {"oké", "0", ""},
        {"org/../../escape", "0", ""},
        {"link", "2", "/etc"},
        {"hard", "1", "SOURCE-SHA"},
        {"chr", "3", ""},
        {"blk", "4", ""},
        {"fifo", "6", ""},
    };

    /// F1 of v383a: the member list is the only guard against writing outside DEST as root, so it is checked WHOLE before the first extraction: one bad member, first or after good ones,
    /// refuses the tar and writes nothing anywhere under the root.
    @Test
    void aTarWithAnyHostileMemberIsRefusedWholeAndNothingIsWrittenAnywhere() throws Exception {
        for (var h : HOSTILE) {
            for (var afterGood : new boolean[] {false, true}) {
                var what = h[0] + " type " + h[1] + (afterGood ? " after good members" : " first");
                var digest = stage(TerraFixture.tarWithMember(PIN, h[0], h[1].charAt(0), h[2].isEmpty() ? null : h[2], afterGood));
                var before = everything();
                var out = install(digest, DEST);

                assertThat(out.rc()).as(what + ": " + out.err()).isEqualTo(REFUSE);
                assertThat(out.err()).as(what).contains("the terra tar");
                assertThat(everything()).as(what + ": <<the target tree is untouched>>").isEqualTo(before);
                assertThat(names()).as(what).containsExactly("incoming");
                assertThat(fx.call().run("terra-sha256", "--pin", PIN, "--tar", TAR).rc()).as(what + ": <<the read verb refuses it too>>").isEqualTo(REFUSE);
            }
        }
    }
}
