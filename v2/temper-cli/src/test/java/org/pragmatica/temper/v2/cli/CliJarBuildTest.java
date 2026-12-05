package org.pragmatica.temper.v2.cli;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.Attributes.Name;
import java.util.jar.JarFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// The shim runs `lib/temper-cli.jar`: the build makes that file under that name, runnable with its dependencies inside, and the
/// whole chain (installer, installed shim, shaded jar) answers `--version`. Surefire runs this class in `integration-test`,
/// after `package`.
class CliJarBuildTest {
    private static final String MAIN = "org.pragmatica.temper.v2.cli.adapter.Main";
    private static final Path BUILT = Path.of("target", "temper-cli.jar");

    @TempDir
    Path home;

    @Test
    void jar_isInTheBuildOutput_runnable_withItsDependenciesInside() throws Exception {
        assertThat(BUILT).isRegularFile();
        try (var jar = new JarFile(BUILT.toFile())) {
            assertThat(jar.getManifest().getMainAttributes().getValue(Name.MAIN_CLASS)).isEqualTo(MAIN);
            assertThat(jar.getEntry(MAIN.replace('.', '/') + ".class")).isNotNull();
            assertThat(jar.getEntry("org/pragmatica/lang/Result.class")).isNotNull();
            assertThat(jar.getEntry("org/pragmatica/temper/v2/protocol/wait/WaitResult.class")).isNotNull();
        }
    }

    @Test
    void installedShim_answersVersion_throughTheBuiltJar() throws Exception {
        var env = Map.of("HOME", home.toString(), "TEMPER_JAVA", ShimFixtures.javaBinary().toString());
        var install = ShimFixtures.run(ShimFixtures.SHIM_DIR.resolve("install-test.sh"), env, BUILT.toString());
        var ran = ShimFixtures.run(home.resolve(".temper/cli/bin/temper"), env, "--version");

        assertThat(install.code()).isZero();
        assertThat(ran.code()).isZero();
        assertThat(ran.out()).isEqualTo(Cli.VERSION + "\n");
        assertThat(Files.exists(home.resolve(".local"))).isFalse();
    }
}
