package org.pragmatica.temper.v2.cli;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// S5 InstallRefusesWithV1CliTest (D:1575-1577, FI31, N3): the PATH installer refuses while v1's `temper-cli.jar` exists, so the
/// two CLIs cannot both be installed. The v1 check is the script's first check. A fixture HOME stands for the real one.
class InstallRefusesWithV1CliTest {
    @TempDir
    Path sandbox;

    private Path home() throws Exception {
        return Files.createDirectories(sandbox.resolve("home"));
    }

    private Path jar() throws Exception {
        return Files.write(sandbox.resolve("temper-cli.jar"), new byte[]{1, 2, 3});
    }

    @Test
    void v1JarPresent_installPathRefuses_andLinksNothing() throws Exception {
        var home = home();

        PathInstallFixtures.fakeV1(home);
        Files.delete(PathInstallFixtures.v1Shim(home));
        PathInstallFixtures.testInstall(home, jar());
        var ran = PathInstallFixtures.installPath(home);

        assertThat(ran.code()).isEqualTo(32);
        assertThat(ran.err()).contains("retire-v1.sh");
        assertThat(Files.exists(PathInstallFixtures.v1Shim(home), LinkOption.NOFOLLOW_LINKS)).isFalse();
        assertThat(PathInstallFixtures.v1Jar(home)).hasBinaryContent(PathInstallFixtures.V1_JAR);
    }

    @Test
    void v1Check_isFirst_beforeTheV2InstallIsLookedAt() throws Exception {
        var home = home();

        PathInstallFixtures.fakeV1(home);
        var ran = PathInstallFixtures.installPath(home);

        assertThat(ran.code()).isEqualTo(32);
        assertThat(PathInstallFixtures.v1Shim(home)).hasContent(PathInstallFixtures.V1_SHIM);
    }

    @Test
    void afterRetire_installPathLinksTemper() throws Exception {
        var home = home();

        PathInstallFixtures.fakeV1(home);
        PathInstallFixtures.testInstall(home, jar());
        assertThat(PathInstallFixtures.retire(home).code()).isZero();
        var ran = PathInstallFixtures.installPath(home);

        assertThat(ran.code()).isZero();
        assertThat(Files.readSymbolicLink(PathInstallFixtures.v1Shim(home))).isEqualTo(home.resolve(".temper/cli/bin/temper"));
    }
}
