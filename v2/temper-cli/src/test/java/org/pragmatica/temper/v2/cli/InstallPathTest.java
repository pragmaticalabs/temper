package org.pragmatica.temper.v2.cli;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// S8 N3 (D:1575-1577): after `install-path.sh`, `temper` on the PATH resolves to `~/.temper/cli/bin/temper` and runs the v2 jar
/// through the link. A fixture HOME stands for the real one.
class InstallPathTest {
    @TempDir
    Path sandbox;

    private Path home() throws Exception {
        return Files.createDirectories(sandbox.resolve("home"));
    }

    @Test
    void temperOnPath_resolvesToTheV2Shim_andRunsTheV2Jar() throws Exception {
        var home = home();
        var jar = ShimFixtures.parentPidJar(Files.createDirectories(sandbox.resolve("build")));

        PathInstallFixtures.testInstall(home, jar);
        var installed = PathInstallFixtures.installPath(home);
        var path = home.resolve(".local/bin") + ":" + System.getenv("PATH");
        var ran = ShimFixtures.run(Path.of("/bin/sh"),
                                   Map.of("HOME", home.toString(), "PATH", path, "TEMPER_JAVA", ShimFixtures.javaBinary().toString()),
                                   "-c", "temper 'a b'");
        var resolved = ShimFixtures.run(Path.of("/bin/sh"), Map.of("HOME", home.toString(), "PATH", path), "-c", "command -v temper");

        assertThat(installed.code()).isZero();
        assertThat(Files.readSymbolicLink(home.resolve(".local/bin/temper"))).isEqualTo(home.resolve(".temper/cli/bin/temper"));
        assertThat(resolved.out().strip()).isEqualTo(home.resolve(".local/bin/temper").toString());
        assertThat(ran.code()).isZero();
        assertThat(ran.out().lines().skip(1).toList()).containsExactly("a b");
    }

    @Test
    void installPath_twice_isTheSameResult() throws Exception {
        var home = home();

        PathInstallFixtures.testInstall(home, jar());
        PathInstallFixtures.installPath(home);
        var again = PathInstallFixtures.installPath(home);

        assertThat(again.code()).isZero();
        assertThat(Files.readSymbolicLink(home.resolve(".local/bin/temper"))).isEqualTo(home.resolve(".temper/cli/bin/temper"));
    }

    @Test
    void noV2Install_refuses_andLinksNothing() throws Exception {
        var home = home();
        var ran = PathInstallFixtures.installPath(home);

        assertThat(ran.code()).isEqualTo(33);
        assertThat(Files.exists(home.resolve(".local/bin/temper"), LinkOption.NOFOLLOW_LINKS)).isFalse();
    }

    @Test
    void aFileAlreadyNamedTemper_refuses_andIsLeftAsItWas() throws Exception {
        var home = home();
        var other = Files.createDirectories(home.resolve(".local/bin")).resolve("temper");

        PathInstallFixtures.testInstall(home, jar());
        Files.writeString(other, "someone else's temper");
        var ran = PathInstallFixtures.installPath(home);

        assertThat(ran.code()).isEqualTo(34);
        assertThat(Files.isSymbolicLink(other)).isFalse();
        assertThat(other).hasContent("someone else's temper");
    }

    private Path shadow() throws Exception {
        var early = Files.createDirectories(sandbox.resolve("early"));
        var other = Files.writeString(early.resolve("temper"), "#!/bin/sh\necho not-the-v2-shim\n");

        Files.setPosixFilePermissions(other, PosixFilePermissions.fromString("rwxr-xr-x"));
        return early;
    }

    private String shadowedPath(Path home, Path early) {
        return early + ":" + home.resolve(".local/bin") + ":" + System.getenv("PATH");
    }

    @Test
    void shadowedByAnEarlierPathEntry_refuses35_namesTheEntry_andKeepsTheLink_soARetryAfterTheFixPasses() throws Exception {
        var home = home();
        var early = shadow();

        PathInstallFixtures.testInstall(home, jar());
        var first = PathInstallFixtures.installPathWith(home, shadowedPath(home, early));
        var second = PathInstallFixtures.installPathWith(home, shadowedPath(home, early));
        var fixed = PathInstallFixtures.installPath(home);

        assertThat(first.code()).isEqualTo(35);
        assertThat(first.err()).contains("shadow").contains(early.toString());
        assertThat(Files.readSymbolicLink(home.resolve(".local/bin/temper"))).isEqualTo(home.resolve(".temper/cli/bin/temper"));
        assertThat(second.code()).isEqualTo(35);
        assertThat(second.err()).contains(early.toString());
        assertThat(fixed.code()).isZero();
    }

    @Test
    void alreadyLinked_butShadowed_stillRefuses35_namingTheEntry() throws Exception {
        var home = home();
        var early = shadow();

        PathInstallFixtures.testInstall(home, jar());
        var linked = PathInstallFixtures.installPath(home);
        var again = PathInstallFixtures.installPathWith(home, shadowedPath(home, early));

        assertThat(linked.code()).isZero();
        assertThat(again.code()).isEqualTo(35);
        assertThat(again.err()).contains("shadow").contains(early.toString());
    }

    @Test
    void localBinNotOnThePath_refuses35_andSaysSo() throws Exception {
        var home = home();

        PathInstallFixtures.testInstall(home, jar());
        var ran = PathInstallFixtures.installPathWith(home, System.getenv("PATH"));

        assertThat(ran.code()).isEqualTo(35);
        assertThat(ran.err()).contains("not on PATH").contains(home.resolve(".local/bin").toString());
    }

    @Test
    void localBinWrittenWithATrailingSlash_isStillTheLink() throws Exception {
        var home = home();

        PathInstallFixtures.testInstall(home, jar());
        var ran = PathInstallFixtures.installPathWith(home, home.resolve(".local/bin") + "/:" + System.getenv("PATH"));

        assertThat(ran.code()).isZero();
    }

    @Test
    void arguments_areUsage() throws Exception {
        var home = home();
        var ran = PathInstallFixtures.installPath(home, "x.jar");

        assertThat(ran.code()).isEqualTo(30);
        assertThat(PathInstallFixtures.everything(home).toList()).isEmpty();
    }

    private Path jar() throws Exception {
        return Files.write(sandbox.resolve("temper-cli.jar"), new byte[]{1, 2, 3});
    }
}
