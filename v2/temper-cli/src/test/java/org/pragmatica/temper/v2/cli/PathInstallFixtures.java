package org.pragmatica.temper.v2.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Stream;

/// Fixtures for the N1/N3 tests: a fake HOME, a fake v1 install in it, and the v2 test install (N2) in it. The real HOME is never
/// touched, because every script call carries the fixture HOME in its environment.
final class PathInstallFixtures {
    static final Path RETIRE = ShimFixtures.SHIM_DIR.resolve("retire-v1.sh");
    static final Path INSTALL_PATH = ShimFixtures.SHIM_DIR.resolve("install-path.sh");
    static final String V1_SHIM = "#!/bin/sh\necho v1-shim\n";
    static final byte[] V1_JAR = {7, 7, 7};

    private PathInstallFixtures() {}

    static Path v1Jar(Path home) {
        return home.resolve(".local/lib/temper/temper-cli.jar");
    }

    static Path v1Shim(Path home) {
        return home.resolve(".local/bin/temper");
    }

    static Path retired(Path home) {
        return home.resolve(".local/lib/temper-v1-retired");
    }

    /// v1 as it sits on the Mac: the shim in `.local/bin`, the jar and a backup jar in `.local/lib/temper`.
    static void fakeV1(Path home) throws IOException {
        Files.createDirectories(v1Shim(home).getParent());
        Files.writeString(v1Shim(home), V1_SHIM);
        Files.createDirectories(v1Jar(home).getParent());
        Files.write(v1Jar(home), V1_JAR);
        Files.write(v1Jar(home).resolveSibling("temper-cli.jar.bak-1"), new byte[]{1});
    }

    /// N2, the test install, run for real into the fixture HOME, with `jar` as the CLI jar.
    static void testInstall(Path home, Path jar) throws Exception {
        var ran = ShimFixtures.run(ShimFixtures.SHIM_DIR.resolve("install-test.sh"), Map.of("HOME", home.toString()), jar.toString());

        if (ran.code() != 0) {
            throw new IllegalStateException("fixture test install failed: " + ran);
        }
    }

    static ShimFixtures.Ran retire(Path home) throws Exception {
        return ShimFixtures.run(RETIRE, Map.of("HOME", home.toString()));
    }

    /// N3 with the fixture's own `~/.local/bin` first on the PATH, so the post-link check finds the link it just made.
    static ShimFixtures.Ran installPath(Path home, String... args) throws Exception {
        return installPathWith(home, home.resolve(".local/bin") + ":" + System.getenv("PATH"), args);
    }

    /// N3 under an explicit caller PATH, the input the post-link check reads.
    static ShimFixtures.Ran installPathWith(Path home, String path, String... args) throws Exception {
        return ShimFixtures.run(INSTALL_PATH, Map.of("HOME", home.toString(), "PATH", path), args);
    }

    static Stream<Path> everything(Path home) throws Exception {
        return Files.walk(home).filter(path -> !path.equals(home));
    }
}
