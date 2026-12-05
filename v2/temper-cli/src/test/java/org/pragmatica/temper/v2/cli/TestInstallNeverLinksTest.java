package org.pragmatica.temper.v2.cli;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// S5 TestInstallNeverLinksTest (D:1674-1676, N2): the test install writes `~/.temper/cli/` only. It never links
/// `~/.local/bin/temper`, even when a file of that name (v1's) is there, and it needs no v1 check. A fixture HOME stands for the
/// real one; the real one is never touched.
class TestInstallNeverLinksTest {
    private static final Path INSTALLER = ShimFixtures.SHIM_DIR.resolve("install-test.sh");

    @TempDir
    Path sandbox;

    private Path home() throws Exception {
        return Files.createDirectories(sandbox.resolve("home"));
    }

    private Path jar() throws Exception {
        return Files.write(sandbox.resolve("temper-cli.jar"), new byte[]{1, 2, 3});
    }

    private ShimFixtures.Ran install(Path home) throws Exception {
        return ShimFixtures.run(INSTALLER, Map.of("HOME", home.toString()), jar().toString());
    }

    private static Stream<Path> everything(Path home) throws Exception {
        return Files.walk(home).filter(path -> !path.equals(home));
    }

    @Test
    void installer_isExecutable() {
        assertThat(Files.isExecutable(INSTALLER)).isTrue();
    }

    @Test
    void install_writesTheShimAndTheJarUnderDotTemperCli() throws Exception {
        var home = home();
        var ran = install(home);

        assertThat(ran.code()).isZero();
        assertThat(home.resolve(".temper/cli/bin/temper")).isExecutable().hasSameBinaryContentAs(ShimFixtures.SHIM_DIR.resolve("temper"));
        assertThat(home.resolve(".temper/cli/lib/temper-cli.jar")).hasBinaryContent(new byte[]{1, 2, 3});
    }

    @Test
    void install_neverCreatesDotLocal_andLinksNothing() throws Exception {
        var home = home();

        install(home);
        assertThat(Files.exists(home.resolve(".local"), LinkOption.NOFOLLOW_LINKS)).isFalse();
        assertThat(everything(home).filter(Files::isSymbolicLink).toList()).isEmpty();
        assertThat(Files.list(home).map(path -> path.getFileName().toString()).collect(Collectors.toSet())).containsExactly(".temper");
    }

    @Test
    void existingV1Name_isLeftExactlyAsItWas() throws Exception {
        var home = home();
        var v1 = Files.createDirectories(home.resolve(".local/bin")).resolve("temper");

        Files.writeString(v1, "#!/bin/sh\necho v1\n");
        var ran = install(home);

        assertThat(ran.code()).isZero();
        assertThat(Files.isSymbolicLink(v1)).isFalse();
        assertThat(v1).hasContent("#!/bin/sh\necho v1\n");
    }

    @Test
    void install_twice_isTheSameResult() throws Exception {
        var home = home();

        install(home);
        var again = install(home);

        assertThat(again.code()).isZero();
        assertThat(home.resolve(".temper/cli/lib/temper-cli.jar")).hasBinaryContent(new byte[]{1, 2, 3});
    }

    @Test
    void noJarArgument_isUsage_andWritesNothing() throws Exception {
        var home = home();
        var ran = ShimFixtures.run(INSTALLER, Map.of("HOME", home.toString()));

        assertThat(ran.code()).isEqualTo(30);
        assertThat(everything(home).toList()).isEmpty();
    }
}
