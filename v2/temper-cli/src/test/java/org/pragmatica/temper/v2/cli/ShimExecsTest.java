package org.pragmatica.temper.v2.cli;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// S5 ShimExecsTest (D:1343, D:1397): the shim `exec`s java, so the JVM's parent is the caller, never a shell the shim left
/// behind. A real JVM runs behind the shim; the one-class jar prints the pid of its own parent.
class ShimExecsTest {
    private static final Path SHIM = ShimFixtures.SHIM_DIR.resolve("temper");

    @TempDir
    Path dir;

    @Test
    void shim_isExecutable() {
        assertThat(Files.isExecutable(SHIM)).isTrue();
    }

    @Test
    void jvmParent_isTheCaller_notAShell() throws Exception {
        var ran = ShimFixtures.run(SHIM,
                                   Map.of("TEMPER_JAVA", ShimFixtures.javaBinary().toString(),
                                          "TEMPER_JAR", ShimFixtures.parentPidJar(dir).toString()));

        assertThat(ran.code()).isZero();
        assertThat(ran.out().lines().findFirst().orElseThrow()).isEqualTo(Long.toString(ProcessHandle.current().pid()));
    }

    @Test
    void arguments_reachTheJvmUnsplit() throws Exception {
        var ran = ShimFixtures.run(SHIM,
                                   Map.of("TEMPER_JAVA", ShimFixtures.javaBinary().toString(),
                                          "TEMPER_JAR", ShimFixtures.parentPidJar(dir).toString()),
                                   "a b",
                                   "--c");

        assertThat(ran.out().lines().skip(1).toList()).containsExactly("a b", "--c");
    }

    @Test
    void exitCode_isTheJvms() throws Exception {
        var ran = ShimFixtures.run(SHIM,
                                   Map.of("TEMPER_JAVA", "/bin/false", "TEMPER_JAR", "unused.jar"));

        assertThat(ran.code()).isEqualTo(1);
    }
}
