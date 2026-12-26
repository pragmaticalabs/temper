package org.pragmatica.temper.v2.ops.update;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// The Terra tail the build reads (CTO ruling 2026-12-13): built by temper-update from a root-owned mirror at the pin, as the build user, into a root-owned cache keyed by the
/// FULL pin; reused when valid; a cache that is foreign, writable or records another pin is removed and rebuilt, never used (enforcer TERRA: terra_cache_valid, build_terra).
class UpdateTerraTest {
    @TempDir
    Path tmp;

    static int builds(UpdateFixture fx) throws Exception {
        return (int) fx.log("terra.log").lines().filter(l -> l.startsWith("terra-build argv:")).count();
    }

    static Path cache(UpdateFixture fx) {
        return fx.root.resolve("var/lib/temper-update/terra/" + fx.shas.get("pin"));
    }

    void plant(UpdateFixture fx, String recordedPin) throws Exception {
        Files.createDirectories(cache(fx));
        Files.writeString(cache(fx).resolve("SOURCE-SHA"), recordedPin + "\n");
        Files.writeString(cache(fx).resolve("SHA256SUMS"), "h  org/x/a.jar\n");
        Files.writeString(cache(fx).resolve("PLANTED"), "planted\n");

        fx.trustState();

        for (var dir : List.of(cache(fx).getParent(), cache(fx))) {  // the host umask of the test JVM may be 002: the planted tree is otherwise trusted-looking
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        for (var file : List.of("SOURCE-SHA", "SHA256SUMS", "PLANTED")) {
            Files.setPosixFilePermissions(cache(fx).resolve(file), PosixFilePermissions.fromString("rw-r--r--"));
        }
    }

    @Test
    void theFirstRunBuildsTheTailAsTheBuildUserFromTheRootOwnedMirrorIntoTheCacheKeyedByTheFullPin() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.main());
        var pin = fx.shas.get("pin");

        assertThat(r.rc()).as("<<first run rc>> %s", r.out()).isZero();
        assertThat(builds(fx)).as("<<the tail is built once>>").isEqualTo(1);
        assertThat(fx.log("terra.log")).as("<<the build reads the root-owned pragmatica mirror at the pin's archive tag>>")
            .contains("repo=" + fx.root.resolve("var/lib/temper-update/pragmatica.git"), "ref=refs/tags/archive/temper-v2-terra-" + pin.substring(0, 12));
        assertThat(fx.log("terra.log").lines().filter(l -> l.startsWith("terra uid:")).toList()).as("<<the tail is built under the build user's uid, not root's>>").containsExactly("terra uid: 61000");
        assertThat(fx.log("tools.log")).as("<<the tail is built in a confined unit of the build user>>").containsPattern("systemd-run .*--unit=tupd-[0-9a-f]{8}-terra.service .*-p User=tupd-[0-9a-f]{8} .*-p ProtectSystem=strict ");
        assertThat(cache(fx).resolve("SOURCE-SHA")).as("<<the cache records its pin>>").hasContent(pin);
        assertThat(cache(fx).resolve("org/x/a.jar")).as("<<the cache holds the build's files>>").isRegularFile();
        assertThat(fx.mvnLines("mvn argv:").get(0)).as("<<the main build reads the cache as its tail>>").contains("-Dmaven.repo.local.tail=" + cache(fx));
        assertThat(fx.buildUsers()).as("<<no build user remains>>").isEmpty();
    }

    @Test
    void theTerraUnitTrustsTheMirrorThroughARootGitconfigTheBuildUserCannotChange() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.main());
        var log = fx.log("terra.log");
        var path = log.lines().filter(l -> l.startsWith("terra gitconfig path: ")).findFirst().orElseThrow().substring("terra gitconfig path: ".length());
        var unit = fx.log("tools.log").lines().filter(l -> l.contains("-terra.service")).findFirst().orElseThrow();
        var writable = java.util.Arrays.asList(unit.replaceFirst(".*-p ReadWritePaths=(.*?) -p ProtectHome.*", "$1").split(" "));

        assertThat(r.rc()).as("<<rc>> %s", r.out()).isZero();
        // git fetch from a local repository runs upload-pack with local_repo_env cleared (GIT_CONFIG_COUNT/GIT_CONFIG_PARAMETERS included); GIT_CONFIG_GLOBAL survives it
        assertThat(path).as("<<the unit names root's file in the run directory>>").endsWith("/gitconfig");
        assertThat(log.lines().filter(l -> l.startsWith("terra gitconfig:")).toList()).as("<<the file names the mirror as safe, exactly>>")
            .containsExactly("terra gitconfig: [safe]", "terra gitconfig: \tdirectory = " + fx.root.resolve("var/lib/temper-update/pragmatica.git"));
        assertThat(log).as("<<the file is root's 0644 before the unit starts>>").contains("terra gitconfig mode: -rw-r--r--", "terra gitconfig owner: writer");
        assertThat(writable).as("<<the file is outside every ReadWritePaths entry, below none of them>>").isNotEmpty().noneMatch(w -> path.equals(w) || path.startsWith(w + "/"));
        assertThat(log.lines().filter(l -> l.startsWith("terra env: GIT_CONFIG")).toList()).as("<<no GIT_CONFIG_COUNT/KEY/VALUE in the unit environment>>")
            .containsExactly("terra env: GIT_CONFIG_GLOBAL=" + path);
    }

    @Test
    void aSecondRunReusesAValidCache() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        assertThat(fx.run(fx.main()).rc()).as("<<first rc>>").isZero();

        var second = fx.run(fx.main());

        assertThat(second.rc()).as("<<second rc>> %s", second.out()).isZero();
        assertThat(builds(fx)).as("<<only a pin change pays the build>>").isEqualTo(1);
    }

    @Test
    void aCacheNotOwnedByTheTrustedUidIsRemovedAndRebuiltNeverUsed() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        plant(fx, fx.shas.get("pin"));
        fx.foreign("/var/lib/temper-update/terra/" + fx.shas.get("pin"), "/var/lib/temper-update/terra/" + fx.shas.get("pin") + "/*");  // the planted cache only, not the .new directory the rebuild makes

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<planted cache rc>> %s", r.out()).isZero();
        assertThat(builds(fx)).as("<<planted cache: rebuilt>>").isEqualTo(1);
        assertThat(cache(fx).resolve("PLANTED")).as("<<the planted file is gone>>").doesNotExist();
    }

    @Test
    void aCacheThatRecordsAnotherPinIsRemovedAndRebuilt() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        plant(fx, "0".repeat(40));

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<mismatched pin rc>> %s", r.out()).isZero();
        assertThat(builds(fx)).as("<<mismatched pin: rebuilt>>").isEqualTo(1);
        assertThat(cache(fx).resolve("PLANTED")).as("<<the mismatched cache is gone>>").doesNotExist();
        assertThat(cache(fx).resolve("SOURCE-SHA")).hasContent(fx.shas.get("pin"));
    }

    @Test
    void aGroupWritableCacheFileIsRemovedAndRebuilt() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        plant(fx, fx.shas.get("pin"));
        fx.addMode(cache(fx).resolve("SHA256SUMS"), PosixFilePermission.GROUP_WRITE);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<writable cache rc>> %s", r.out()).isZero();
        assertThat(builds(fx)).as("<<writable cache: rebuilt>>").isEqualTo(1);
    }

    @Test
    void aTerraBuildThatFailsFailsTheRunAndLeavesNoCacheAndNoUser() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("terra-fail");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<terra failure rc>> %s", r.out()).isEqualTo(4);
        assertThat(cache(fx)).as("<<no cache after a failed build>>").doesNotExist();
        assertThat(fx.buildUsers()).as("<<no build user>>").isEmpty();
        assertThat(fx.log("mvn.log")).as("<<the main build never ran>>").isEmpty();
        assertThat(fx.log("install.log")).as("<<nothing installed>>").isEmpty();
    }

    @Test
    void aTerraOutputFileWithASecondLinkIsRefusedAndNeverCached() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("terra-hardlink");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<hardlinked terra file rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<hardlinked terra file named>>").contains("a.jar has 2 links");
        assertThat(cache(fx)).as("<<no cache after a hardlinked file>>").doesNotExist();
        assertThat(fx.log("mvn.log")).as("<<the main build never ran>>").isEmpty();
    }

    @Test
    void aTerraOutputFileTheBuildUserDoesNotOwnIsRefusedAndNeverCached() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.foreign("/var/lib/temper-update/work/*/terra-stage/out/org/x/a.jar");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<foreign terra file rc>> %s", r.out()).isEqualTo(4);
        assertThat(r.out()).as("<<foreign terra file named>>").contains("a.jar is owned by uid").contains("not the build user");
        assertThat(cache(fx)).as("<<no cache after a foreign file>>").doesNotExist();
    }

    @Test
    void aBuildOutputThatRecordsAnotherPinIsNeverPutInPlace() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("terra-wrongpin");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<wrong recorded pin rc>> %s", r.out()).isEqualTo(4);
        assertThat(cache(fx)).as("<<no cache under the pin's name>>").doesNotExist();
        assertThat(fx.log("install.log")).as("<<nothing installed>>").isEmpty();
    }

    @Test
    void aPinThatTheArchiveTagDoesNotCarryFailsBeforeAnyTerraBuild() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var pin = fx.shas.get("pin");
        var p = HermeticProcess.start(new ProcessBuilder("git", "--git-dir=" + fx.dir.resolve("terra.git"), "tag", "-d", "archive/temper-v2-terra-" + pin.substring(0, 12)).redirectErrorStream(true));

        p.getInputStream().readAllBytes();
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<tag gone rc>> %s", r.out()).isEqualTo(4);
        assertThat(builds(fx)).as("<<no terra build>>").isZero();
        assertThat(fx.buildUsers()).as("<<no build user>>").isEmpty();
    }

    @Test
    void aPragmaticaMirrorNotOwnedByTheTrustedUidIsRefusedBeforeTheTerraBuild() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        assertThat(fx.run(fx.main()).rc()).as("<<first rc>>").isZero();
        deleteTree(cache(fx));
        fx.foreign("/var/lib/temper-update/pragmatica.git/objects/*/*");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<foreign pragmatica mirror rc>> %s", r.out()).isEqualTo(3);
        assertThat(builds(fx)).as("<<no second terra build>>").isEqualTo(1);
        assertThat(fx.buildUsers()).as("<<no build user>>").isEmpty();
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
