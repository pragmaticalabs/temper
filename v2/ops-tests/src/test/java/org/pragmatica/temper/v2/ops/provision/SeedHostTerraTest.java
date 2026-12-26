package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;

/// The frozen Terra on a host (#361 b, C-361b): rows w21 (the dir /srv/temper/m2-seed-terra-<pin12>, root-io `install-terra`) and w22 (the link /srv/temper/m2-seed-terra). The pin comes from the
/// commit at --tip, the expected sha256 from the RELEASE record; a tar that does not match either, or whose jars do not match its SHA256SUMS, is refused BEFORE the first write, so the link never
/// moves to unchecked bytes. The fixture runs the real seed-host and the real root-io.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class SeedHostTerraTest {
    static final String PIN = TerraFixture.PIN;
    static final String P12 = PIN.substring(0, 12);

    @TempDir
    Path work;

    SeedHostFixture fx;
    Path repo;
    String commit;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SeedHostFixture(work);
        repo = Files.createDirectories(work.resolve("src"));
        git("init", "-q");
        git("config", "gc.auto", "0");
        git("config", "maintenance.auto", "false");
        git("config", "gc.autoDetach", "false");
        commit = commitPin(PIN);
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.relax();
    }

    private String git(String... args) throws Exception {
        var command = new ArrayList<String>(List.of("/usr/bin/git", "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "-C", repo.toString()));

        command.addAll(List.of(args));

        var out = SeedHostFixture.run(command);

        assertThat(out.rc()).as(String.join(" ", args) + ": " + out.out()).isZero();

        try (Stream<Path> all = Files.walk(repo)) {
            for (var p : (Iterable<Path>) all::iterator) {
                if (!Files.isSymbolicLink(p)) {
                    var perms = Files.getPosixFilePermissions(p);

                    perms.removeAll(List.of(PosixFilePermission.GROUP_WRITE, PosixFilePermission.OTHERS_WRITE));
                    Files.setPosixFilePermissions(p, perms);
                }
            }
        }

        return out.out().strip();
    }

    private String commitPin(String pin) throws Exception {
        Files.createDirectories(repo.resolve("v2/ci"));
        Files.writeString(repo.resolve("v2/ci/terra-pin"), pin + "\n");
        git("add", "-A");
        git("commit", "-q", "-m", "pin " + pin.substring(0, 12));

        return git("rev-parse", "HEAD");
    }

    private SeedHostFixture.Out apply(String tip, String pin, String... extra) throws Exception {
        var args = new ArrayList<>(List.of("--through", "S2", "--tip", tip, "--src", repo.toString(), "--terra-tar", "/srv/temper/incoming/" + TerraFixture.name(pin),
                                           "--release-record", "/srv/temper/incoming/RELEASE-RECORD"));

        args.addAll(List.of(extra));

        return fx.apply(args.toArray(String[]::new));
    }

    private Path dir(String pin) {
        return fx.root.resolve("srv/temper/m2-seed-terra-" + pin.substring(0, 12));
    }

    private Path link() {
        return fx.root.resolve("srv/temper/m2-seed-terra");
    }

    private static String modes(Path p) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(p));
    }

    @Test
    void theTableListsTheTerraRowsAndReadsNothing() throws Exception {
        var rows = fx.table("--through", "S2").stream().filter(r -> List.of("w20", "w21", "w22").contains(r[0])).toList();

        assertThat(rows).extracting(r -> r[0] + " " + r[1] + " " + r[2] + " " + r[3])
                        .containsExactly("w20 S2 dir /srv/temper/incoming", "w21 S2 terra /srv/temper/m2-seed-terra-<pin12>", "w22 S2 link /srv/temper/m2-seed-terra");
    }

    @Test
    void anApplyWithoutTheTerraArgumentsIsRefusedNamingThemAndWritesNothing() throws Exception {
        var before = fx.snapshot();
        var out = fx.applyBare("--through", "S2");

        assertThat(out.out()).contains("--src, --terra-tar, --release-record missing");
        fx.assertRefused(out, before);
        assertThat(out.out()).doesNotContain("skip");

        var partial = fx.applyBare("--through", "S2", "--src", fx.terraSrc.toString());

        assertThat(partial.out()).contains("--terra-tar, --release-record missing");
        fx.assertRefused(partial, before);
    }

    @Test
    void theTarIsInstalledReadOnlyAndTheLinkPointsAtIt() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);

        var out = apply(commit, PIN);

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(Files.readSymbolicLink(link())).isEqualTo(Path.of("m2-seed-terra-" + P12));
        assertThat(modes(dir(PIN))).isEqualTo("r-xr-xr-x");
        assertThat(modes(dir(PIN).resolve("org"))).isEqualTo("r-xr-xr-x");
        assertThat(modes(dir(PIN).resolve(TerraFixture.JAR_PATH))).isEqualTo("r--r--r--");
        assertThat(modes(dir(PIN).resolve("SHA256SUMS"))).isEqualTo("r--r--r--");
        assertThat(Files.readString(dir(PIN).resolve("SOURCE-SHA"))).isEqualTo(PIN + "\n");
        assertThat(fx.writeCalls(0)).anyMatch(c -> c.startsWith("install-terra --pin " + PIN + " --digest sha256:")).contains("symlink m2-seed-terra-" + P12 + " /srv/temper/m2-seed-terra");
        assertThat(fx.ledgerLines()).hasSize(1);
    }

    @Test
    void theDirIsMadeBeforeTheLink() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);
        assertThat(apply(commit, PIN).rc()).isZero();

        var calls = fx.writeCalls(0);
        var install = calls.stream().filter(c -> c.startsWith("install-terra")).findFirst().orElseThrow();
        var symlink = calls.stream().filter(c -> c.startsWith("symlink m2-seed-terra-")).findFirst().orElseThrow();

        assertThat(calls.indexOf(install)).isLessThan(calls.indexOf(symlink));
    }

    @Test
    void aTarWithOneAlteredJarInstallsNothingAndLeavesTheLinkAndTheHostAsTheyWereWithANamedRefusal() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN, "ALTERED-BYTES", "JAR-BYTES"), PIN, commit, null);

        var before = fx.snapshot();
        var out = apply(commit, PIN);

        assertThat(out.out()).contains("core-1.0.jar does not match SHA256SUMS");
        fx.assertRefused(out, before);
        assertThat(dir(PIN)).doesNotExist();
        assertThat(Files.exists(link(), java.nio.file.LinkOption.NOFOLLOW_LINKS)).isFalse();
    }

    @Test
    void aTarThatDoesNotMatchTheReleaseRecordShaInstallsNothingAndLeavesTheLink() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, "9".repeat(64));

        var before = fx.snapshot();
        var out = apply(commit, PIN);

        assertThat(out.out()).contains("not " + "9".repeat(64) + " as the RELEASE record says");
        fx.assertRefused(out, before);
        assertThat(dir(PIN)).doesNotExist();
    }

    @Test
    void aRecordOfAnotherTipIsRefused() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, "ee".repeat(20), null);

        var before = fx.snapshot();
        var out = apply(commit, PIN);

        assertThat(out.out()).contains("is not the RELEASE record of --tip");
        fx.assertRefused(out, before);
    }

    @Test
    void aRecordWithoutTheTerraArtifactLineIsRefused() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);
        fx.plant("srv/temper/incoming/RELEASE-RECORD", "sha " + commit + "\nartifact " + "0".repeat(64) + "  agent-" + commit + ".tar\n");
        fx.tighten();

        var before = fx.snapshot();
        var out = apply(commit, PIN);

        assertThat(out.out()).contains("has 0 artifact lines for terra-" + P12 + ".tar");
        fx.assertRefused(out, before);
    }

    @Test
    void aJarTheSumsDoNotListIsRefusedBeforeTheFirstWrite() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN, "JAR-BYTES", "JAR-BYTES", "org/pragmatica-lite/core/1.0/evil-1.0.jar", "EVIL"), PIN, commit, null);

        var before = fx.snapshot();
        var out = apply(commit, PIN);

        assertThat(out.out()).contains("evil-1.0.jar is a jar that SHA256SUMS does not list");
        fx.assertRefused(out, before);
    }

    @Test
    void aTarWhoseSourceShaIsNotTheCommitsPinIsRefused() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(TerraFixture.OTHER_PIN, "JAR-BYTES", "JAR-BYTES"), PIN, commit, null);

        var before = fx.snapshot();
        var out = apply(commit, PIN);

        assertThat(out.out()).contains("SOURCE-SHA is not the pin " + PIN);
        fx.assertRefused(out, before);
    }

    @Test
    void thePinIsTheCommitsNotTheHostsEvenWhenTheHostHoldsAnotherPinsDirAndLink() throws Exception {
        // the host holds a finished dir and the link for OTHER_PIN; the commit says PIN. A run that took the pin from the host would adopt that dir and install nothing.
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);
        plantDir(dir(TerraFixture.OTHER_PIN), TerraFixture.tar(TerraFixture.OTHER_PIN));
        Files.createSymbolicLink(link(), Path.of("m2-seed-terra-" + TerraFixture.OTHER_PIN.substring(0, 12)));

        var out = apply(commit, PIN);

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(fx.writeCalls(0)).anyMatch(c -> c.startsWith("install-terra --pin " + PIN + " "));
        assertThat(Files.readSymbolicLink(link())).isEqualTo(Path.of("m2-seed-terra-" + P12));
        assertThat(dir(PIN)).isDirectory();
    }

    @Test
    void aPinBumpMakesANewDirSwitchesTheLinkAndKeepsTheOldDir() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);
        assertThat(apply(commit, PIN).rc()).isZero();

        var next = commitPin(TerraFixture.OTHER_PIN);

        TerraFixture.stage(fx, TerraFixture.tar(TerraFixture.OTHER_PIN), TerraFixture.OTHER_PIN, next, null);
        fx.resetLogs();

        var out = apply(next, TerraFixture.OTHER_PIN);

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(Files.readSymbolicLink(link())).isEqualTo(Path.of("m2-seed-terra-" + TerraFixture.OTHER_PIN.substring(0, 12)));
        assertThat(dir(TerraFixture.OTHER_PIN)).isDirectory();
        assertThat(dir(PIN)).as("<<the old dir is kept until the next bump>>").isDirectory();
        assertThat(Files.readString(dir(PIN).resolve("SOURCE-SHA"))).isEqualTo(PIN + "\n");
        assertThat(fx.writeCalls(0)).noneMatch(c -> c.startsWith("remove"));
    }

    @Test
    void aBadTarAtAPinBumpLeavesTheLinkOnTheOldDir() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);
        assertThat(apply(commit, PIN).rc()).isZero();

        var next = commitPin(TerraFixture.OTHER_PIN);

        TerraFixture.stage(fx, TerraFixture.tar(TerraFixture.OTHER_PIN, "ALTERED", "JAR-BYTES"), TerraFixture.OTHER_PIN, next, null);
        fx.resetLogs();

        var before = fx.snapshot();
        var out = apply(next, TerraFixture.OTHER_PIN);

        fx.assertRefused(out, before);
        assertThat(Files.readSymbolicLink(link())).isEqualTo(Path.of("m2-seed-terra-" + P12));
    }

    @Test
    void aRerunWritesNothingAndAppendsNoLedgerLine() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);
        assertThat(apply(commit, PIN).rc()).isZero();

        var before = fx.snapshot();
        var lines = fx.ledgerLines();

        fx.resetLogs();

        var out = apply(commit, PIN);

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(out.out()).contains("DONE nothing changed");
        assertThat(fx.writeCalls(0)).isEmpty();
        assertThat(fx.snapshot()).isEqualTo(before);
        assertThat(fx.ledgerLines()).isEqualTo(lines);
    }

    @Test
    void anExistingDirFromAnEarlierRunIsKeptAndOnlyTheLinkIsWritten() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);
        assertThat(apply(commit, PIN).rc()).isZero();
        fx.reboot();  // a reboot ends the live state (the user manager slice) that unseed names with rc 6 while it persists
        assertThat(fx.unseed().rc()).isZero();
        assertThat(Files.exists(link(), java.nio.file.LinkOption.NOFOLLOW_LINKS)).as("<<unseed removes the link>>").isFalse();
        assertThat(dir(PIN)).as("<<and keeps the dir>>").isDirectory();

        fx.resetLogs();

        var out = apply(commit, PIN);

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(out.out()).containsPattern("plan w21 +SKIP");
        assertThat(fx.writeCalls(0)).noneMatch(c -> c.startsWith("install-terra"));
        assertThat(Files.readSymbolicLink(link())).isEqualTo(Path.of("m2-seed-terra-" + P12));
    }

    /// C-361c, bigboy's exact case: an interim dir AT THE PIN'S NAME, made from the same source but not by install-terra (no FROM-TAR stamp), the link on it. ONE run, no owner step: the tar's
    /// dir takes the name (an atomic exchange, so the link never dangles), the interim dir is kept beside it as <name>.interim-<UTC> exactly as it was.
    @Test
    void anInterimDirAtThePinsNameIsReplacedByTheTarsDirAndKeptAsideInOneRun() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);
        plantDir(dir(PIN), TerraFixture.tar(PIN));
        Files.createSymbolicLink(link(), Path.of("m2-seed-terra-" + P12));
        fx.resetLogs();

        var out = apply(commit, PIN);

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(fx.writeCalls(0)).anyMatch(c -> c.startsWith("install-terra --pin " + PIN + " "));
        assertThat(Files.readString(dir(PIN).resolve("FROM-TAR"))).isEqualTo(TerraFixture.sha256(TerraFixture.tar(PIN)) + "\n");
        assertThat(Files.readSymbolicLink(link())).isEqualTo(Path.of("m2-seed-terra-" + P12));
        assertThat(Files.exists(link())).as("<<the link resolves>>").isTrue();

        try (var names = Files.list(dir(PIN).getParent())) {
            var asides = names.filter(p -> p.getFileName().toString().startsWith("m2-seed-terra-" + P12 + ".interim-")).toList();

            assertThat(asides).hasSize(1);
            assertThat(asides.get(0).resolve("SOURCE-SHA")).exists();
            assertThat(asides.get(0).resolve("FROM-TAR")).doesNotExist();
            assertThat(modes(asides.get(0))).isEqualTo("r-xr-xr-x");
        }

        assertThat(fx.writeCalls(0)).noneMatch(c -> c.startsWith("remove"));
    }

    @Test
    void aDirWhoseStampNamesAnotherTarIsRefused() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);
        assertThat(apply(commit, PIN).rc()).isZero();
        fx.tighten();
        Files.setPosixFilePermissions(dir(PIN), PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(dir(PIN).resolve("FROM-TAR"), PosixFilePermissions.fromString("rw-r--r--"));
        Files.writeString(dir(PIN).resolve("FROM-TAR"), "0".repeat(64) + "\n");
        fx.resetLogs();

        var out = apply(commit, PIN);

        assertThat(out.rc()).as(out.out()).isNotZero();
        assertThat(out.out()).contains("FROM-TAR");
        assertThat(fx.writeCalls(0)).noneMatch(c -> c.startsWith("install-terra"));
    }

    @Test
    void aLinkPointingElsewhereIsRefusedNotReplaced() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);
        Files.createDirectories(fx.root.resolve("srv/temper"));
        Files.createSymbolicLink(link(), Path.of("elsewhere"));

        var before = fx.snapshot();

        fx.assertRefused(apply(commit, PIN), before);
    }

    @Test
    void unseedRemovesTheLinkAndNeverTheDir() throws Exception {
        TerraFixture.stage(fx, TerraFixture.tar(PIN), PIN, commit, null);
        assertThat(apply(commit, PIN).rc()).isZero();
        fx.resetLogs();

        fx.reboot();  // a reboot ends the live state (the user manager slice) that unseed names with rc 6 while it persists
        assertThat(fx.unseed().rc()).isZero();
        assertThat(fx.writeCalls(0)).contains("remove /srv/temper/m2-seed-terra");
        assertThat(dir(PIN)).isDirectory();
    }

    /// Lays the tar's content down as a finished root-owned tree, the way an owner copy would be: dirs 0555, files 0444.
    private void plantDir(Path to, byte[] tar) throws Exception {
        var scratch = Files.createDirectories(work.resolve("untar"));
        var file = scratch.resolve("t.tar");

        Files.write(file, tar);
        Files.createDirectories(to);

        var out = SeedHostFixture.run(List.of("/usr/bin/tar", "-xf", file.toString(), "-C", to.toString()));

        assertThat(out.rc()).as(out.out()).isZero();

        try (Stream<Path> all = Files.walk(to)) {
            for (var p : (Iterable<Path>) all::iterator) {
                Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(Files.isDirectory(p) ? "r-xr-xr-x" : "r--r--r--"));
            }
        }

        fx.tighten();
        assertThat(Set.of(modes(to))).containsExactly("r-xr-xr-x");
    }
}
