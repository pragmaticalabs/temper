package org.pragmatica.temper.v2.cli;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// N3 (D:1575-1577): `~/.local/bin/temper` is a link to the shim, and the shim finds `../lib/temper-cli.jar` next to the shim it
/// links to, not next to the link. No TEMPER_JAR here: the default jar path is the thing measured.
class ShimResolvesItsLinkTest {
    @TempDir
    Path dir;

    private Path installShimWithJar() throws Exception {
        var bin = Files.createDirectories(dir.resolve("cli/bin"));
        var lib = Files.createDirectories(dir.resolve("cli/lib"));
        var shim = Files.copy(ShimFixtures.SHIM_DIR.resolve("temper"), bin.resolve("temper"));

        Files.setPosixFilePermissions(shim, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.copy(ShimFixtures.parentPidJar(Files.createDirectories(dir.resolve("build"))), lib.resolve("temper-cli.jar"));
        return shim;
    }

    private ShimFixtures.Ran runVia(Path link) throws Exception {
        return ShimFixtures.run(link, Map.of("TEMPER_JAVA", ShimFixtures.javaBinary().toString()), "a b");
    }

    @Test
    void absoluteLink_findsTheJarBesideTheShim() throws Exception {
        var shim = installShimWithJar();
        var link = Files.createSymbolicLink(Files.createDirectories(dir.resolve("local/bin")).resolve("temper"), shim);
        var ran = runVia(link);

        assertThat(ran.code()).isZero();
        assertThat(ran.out().lines().skip(1).toList()).containsExactly("a b");
    }

    @Test
    void relativeLink_findsTheJarBesideTheShim() throws Exception {
        installShimWithJar();
        var linkDir = Files.createDirectories(dir.resolve("local/bin"));
        var link = Files.createSymbolicLink(linkDir.resolve("temper"), Path.of("../../cli/bin/temper"));
        var ran = runVia(link);

        assertThat(ran.code()).isZero();
        assertThat(ran.out().lines().skip(1).toList()).containsExactly("a b");
    }

    @Test
    void linkOfALink_findsTheJarBesideTheShim() throws Exception {
        var shim = installShimWithJar();
        var first = Files.createSymbolicLink(Files.createDirectories(dir.resolve("one")).resolve("temper"), shim);
        var second = Files.createSymbolicLink(Files.createDirectories(dir.resolve("two")).resolve("temper"), first);
        var ran = runVia(second);

        assertThat(ran.code()).isZero();
        assertThat(ran.out().lines().skip(1).toList()).containsExactly("a b");
    }
}
