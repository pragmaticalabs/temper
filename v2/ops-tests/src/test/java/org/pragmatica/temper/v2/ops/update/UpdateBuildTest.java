package org.pragmatica.temper.v2.ops.update;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Enforcers INPUTS (inputs_trusted, prepare_build), BUILDUSER (build_user_create/drop, remove_user, cleanup), FRESH (sweep, make_run_dir) and COPY (open_below,
/// copy_regular) of `temper-update`: the build is made by a throwaway unprivileged user, from inputs nobody but root can write, into a fresh directory root copies from.
class UpdateBuildTest {
    @TempDir
    Path tmp;

    static final String TAIL = "/var/lib/temper-update/terra/terra-aaaaaaaaaaaa";
    static final String MAVEN = "/usr/local/lib/temper-tools/apache-maven-t";
    static final String JAVA = "/usr/local/lib/temper-tools/zulu-t";

    // ---- INPUTS -------------------------------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {TAIL + "/repo/x.jar", TAIL, MAVEN + "/bin/mvn", MAVEN, JAVA + "/bin/java", "/usr/local/lib/temper-tools", "/usr/local/lib/temper-v2/provision/toolchain",
                            "/var/lib/temper-update/work/*/build-src/v2/pom.xml", "/var/lib/temper-update/work/*/build-src/.git/HEAD"})
    void anInputThatIsNotOwnedByTheTrustedUidRefusesBeforeAnyBuildUserExists(String pattern) throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.foreign(pattern);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<foreign input %s rc>> %s", pattern, r.out()).isEqualTo(3);
        assertThat(fx.log("tools.log")).as("<<foreign input %s: no useradd>>", pattern).doesNotContain("useradd");
        assertThat(fx.log("mvn.log")).as("<<foreign input %s: no build>>", pattern).isEmpty();
        assertThat(fx.log("install.log")).as("<<foreign input %s: nothing installed>>", pattern).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {TAIL + "/repo/x.jar", MAVEN + "/bin/mvn", JAVA + "/bin/java", TAIL + "/repo"})
    void aGroupOrOtherWritableInputRefusesBeforeAnyBuildUserExists(String host) throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.addMode(fx.hostPath(host), PosixFilePermission.OTHERS_WRITE);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<writable input %s rc>> %s", host, r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<writable input named>>").contains("group/other-writable");
        assertThat(fx.log("tools.log")).as("<<writable input %s: no useradd>>", host).doesNotContain("useradd");
    }

    @Test
    void anAbsentFrozenTerraRepositoryRefusesAndSaysWhere() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        deleteTree(fx.hostPath(TAIL));

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<absent tail rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<absent tail named>>").contains(TAIL);
        assertThat(fx.log("tools.log")).as("<<absent tail: no useradd>>").doesNotContain("useradd");
    }

    @Test
    void aLinkLeavingAToolchainTreeIsRefusedAndOneInsideItIsKept() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var inside = fx.hostPath(JAVA + "/bin/java-link");

        Files.createSymbolicLink(inside, Path.of("java"));

        var ok = fx.run(fx.main());

        assertThat(ok.rc()).as("<<a link inside the java tree is kept rc>> %s", ok.out()).isZero();
        Files.delete(inside);
        Files.createSymbolicLink(fx.hostPath(JAVA + "/bin/escape"), Path.of("/etc"));

        var bad = fx.run(fx.main());

        assertThat(bad.rc()).as("<<a link leaving the java tree rc>> %s", bad.out()).isEqualTo(3);
        assertThat(bad.out()).as("<<escaping link named>>").contains("/bin/escape is a link");
    }

    // ---- the build: who, with what, from where ---------------------------------------------------------------------------------------------

    @Test
    void theBuildRunsAsTheFreshUnprivilegedUserWithAnEmptyEnvironmentAndAFreshEmptyRepository() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<happy rc>> %s", r.out()).isZero();

        var tools = fx.log("tools.log");

        assertThat(tools).as("<<the build user is a system user without home or shell>>").containsPattern("useradd --system --no-create-home --home-dir \\S+/home --shell /usr/sbin/nologin tupd-[0-9a-f]{8}");
        assertThat(tools).as("<<the build runs under setpriv as the new uid, no groups>>").contains("setpriv --reuid=61000 --regid=61000 --clear-groups");
        assertThat(tools.indexOf("setpriv --reuid=61000 --regid=61000 --clear-groups " + fx.dir.resolve("tools/env"))).as("<<the build is started under env -i>>").isNotNegative();
        var envKeys = fx.mvnLines("mvn env:").stream().map(l -> l.substring("mvn env: ".length()).split("=")[0]).toList();

        assertThat(envKeys).as("<<the build's environment holds what root set>>").contains("HOME", "TMPDIR", "LC_ALL", "JAVA_HOME", "PATH");
        assertThat(envKeys).as("<<nothing of the caller's environment reaches the build>>").isSubsetOf("HOME", "TMPDIR", "LC_ALL", "JAVA_HOME", "PATH", "PWD", "SHLVL", "_", "OLDPWD");
        assertThat(fx.mvnLines("mvn argv:").get(0)).as("<<recipe flags, own settings, own repository, the frozen tail>>")
            .contains("-B -f v2/pom.xml clean verify -DskipTests -Dtemper.tip=" + fx.main(), "-Dmaven.repo.local=", "/m2", "-Dmaven.repo.local.tail=", TAIL, "-s ", "-gs ");
        assertThat(fx.mvnLines("mvn m2 entries:").get(0).trim()).as("<<the repository is fresh and empty>>").endsWith("0");
        assertThat(fx.mvnLines("mvn pwd:").get(0)).as("<<the build runs in the build checkout>>").endsWith("/build-src");
        assertThat(fx.log("tools.log")).as("<<the checkout is handed to the build user>>").containsPattern("chown -R 61000:61000 \\S+/build-src");
    }

    @Test
    void theUserIsGoneAfterASuccessfulRunAndBeforeAnythingIsInstalled() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.main());
        var tools = fx.log("tools.log");

        assertThat(r.rc()).as("<<happy rc>> %s", r.out()).isZero();
        assertThat(fx.buildUsers()).as("<<no build user remains after success>>").isEmpty();
        assertThat(tools).as("<<the user is removed>>").containsPattern("userdel tupd-[0-9a-f]{8}");
        assertThat(tools.lines().filter(l -> l.startsWith("userdel")).count()).as("<<removed once>>").isEqualTo(1);
        assertThat(fx.workEntries()).as("<<the run directory is removed>>").isEmpty();
    }

    @Test
    void aFailedBuildLeavesNoUserNoRunDirectoryAndInstallsNothing() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("mvn-fail");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<failed build rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<failed build says so>>").contains("the build failed");
        assertThat(fx.buildUsers()).as("<<no build user after a failed build>>").isEmpty();
        assertThat(fx.log("tools.log")).as("<<the failed build's user was removed>>").containsPattern("userdel tupd-[0-9a-f]{8}");
        assertThat(fx.workEntries()).as("<<no run directory after a failed build>>").isEmpty();
        assertThat(fx.log("install.log")).as("<<a failed build installs nothing>>").isEmpty();
    }

    @Test
    void aKilledRunLeavesNoUserAndNoRunDirectory() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("mvn-sleep");

        var p = fx.start(fx.entry(), Map.of(), fx.main());

        waitFor(fx.state.resolve("mvn-started"));
        p.destroy();

        assertThat(p.waitFor(60, TimeUnit.SECONDS)).as("<<the killed run ended>>").isTrue();
        assertThat(fx.buildUsers()).as("<<no build user after a killed run>>").isEmpty();
        assertThat(fx.log("tools.log")).as("<<the killed run removed its user>>").containsPattern("userdel tupd-[0-9a-f]{8}");
        assertThat(fx.log("tools.log")).as("<<every process of the user was killed first>>").contains("kill -KILL -1");
        assertThat(fx.workEntries()).as("<<no run directory after a killed run>>").isEmpty();
        assertThat(fx.log("install.log")).as("<<a killed run installs nothing>>").isEmpty();
    }

    @Test
    void anAccountLeftByAnEarlierKilledRunIsReapedAtStart() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.writeString(fx.root.resolve("etc/passwd"), String.join("\n", fx.passwd()) + "\ntupd-deadbeef:x:61999:61999::/nonexistent:/usr/sbin/nologin\n");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<reaping rc>> %s", r.out()).isZero();
        assertThat(fx.buildUsers()).as("<<the stale account is gone>>").isEmpty();
        assertThat(fx.log("tools.log")).as("<<the stale account was removed by name>>").contains("userdel tupd-deadbeef");
        assertThat(fx.log("tools.log")).as("<<its processes were killed>>").contains("setpriv --reuid=61999 --regid=61999 --clear-groups");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1001", "1002", "1003", "1000", "0"})
    void aBuildUserWithTheUidOfRootAetherTemperTemperdOrTpcIsRefusedAndRemoved(String uid) throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.put("useradd-uid", uid);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<uid %s rc>> %s", uid, r.out()).isEqualTo(3);
        assertThat(fx.buildUsers()).as("<<uid %s: the account is removed>>", uid).isEmpty();
        assertThat(fx.log("mvn.log")).as("<<uid %s: nothing was built>>", uid).isEmpty();
        assertThat(fx.log("install.log")).as("<<uid %s: nothing installed>>", uid).isEmpty();
    }

    @Test
    void aBuildUserWithASupplementaryGroupIsRefusedAndRemoved() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.put("groups-extra", "999");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<extra group rc>> %s", r.out()).isEqualTo(3);
        assertThat(fx.buildUsers()).as("<<extra group: the account is removed>>").isEmpty();
        assertThat(fx.log("mvn.log")).as("<<extra group: nothing was built>>").isEmpty();
    }

    @Test
    void aUserThatSurvivesUserdelIsAFailureNotASuccess() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("userdel-fail");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<userdel failure rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<userdel failure named>>").contains("userdel");
        assertThat(fx.log("install.log")).as("<<a persisting user installs nothing>>").isEmpty();
    }

    // ---- FRESH and COPY -----------------------------------------------------------------------------------------------------------------

    @Test
    void anEarlierRunsDirectoriesAreRemovedAndOutHoldsExactlyTheFourFreshArtifacts() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var old = fx.root.resolve("var/lib/temper-update/work/run-old/out");

        Files.createDirectories(old);
        Files.writeString(old.resolve("agent-OLD.tar"), "stale");
        Files.writeString(fx.root.resolve("var/lib/temper-update/work/loose-file"), "stale");

        var r = fx.run(fx.main());
        var sha = fx.main();

        assertThat(r.rc()).as("<<stale work rc>> %s", r.out()).isZero();
        assertThat(fx.workEntries()).as("<<the stale entries are gone>>").isEmpty();
        assertThat(fx.log("install.log").lines().filter(l -> l.startsWith("out: ")).toList())
            .as("<<the installers read exactly the four fresh artifacts>>")
            .containsExactly("out: RELEASE-" + sha + ".sha256 agent-" + sha + ".tar agent-" + sha + ".tar.sha256 temperd-terra.zip");
    }

    @Test
    void anArtifactThatIsALinkIsRefusedNotFollowed() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("mvn-symlink");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<linked artifact rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<linked artifact named>>").contains("temperd-terra.zip");
        assertThat(fx.buildUsers()).as("<<linked artifact: user removed>>").isEmpty();
        assertThat(fx.log("install.log")).as("<<linked artifact: nothing installed>>").isEmpty();
    }

    static void waitFor(Path file) throws Exception {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);

        while (!Files.exists(file) && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(file).as("<<the fake build started>>").exists();
    }

    static void deleteTree(Path root) throws Exception {
        try (var s = Files.walk(root)) {
            for (var p : s.sorted(java.util.Comparator.reverseOrder()).toList()) {
                p.toFile().setWritable(true);
                Files.delete(p);
            }
        }
    }
}
