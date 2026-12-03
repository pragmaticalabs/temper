package org.pragmatica.temper.v2.temperd;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 Invariant B, "Terra is the frozen one" (design 5.5 a), breaking input "a `1.0.0-rc5` jar of another build placed in the seed":
/// every `org.pragmatica-lite*` jar on the test classpath has, in the frozen `SHA256SUMS`, a line with the same SHA-256 AND the same
/// repository-relative path. This is the test-time twin of `check-pragmatica-jars.sh`, which runs at `verify` over the resolved
/// jars and writes the `dist/` file (`target/dist/pragmatica-jars.sha256`): that file does not exist yet while surefire runs in
/// `clean verify`, so the test reads the same inputs the script reads, the classpath it runs on and the first entry of
/// `maven.repo.local.tail`. Fail closed, as the script does: no sums, or no pragmatica jar on the classpath, is a failure.
class TerraJarsMatchFrozenTest {
    private static final String REPOSITORY_MARK = "/org/pragmatica-lite/";

    @TempDir
    Path directory;

    @Test
    void everyPragmaticaJarOnTheTestClasspath_equalsTheFrozenSums() throws IOException {
        var tail = System.getProperty("maven.repo.local.tail", "");

        assertThat(tail).as("maven.repo.local.tail (the frozen repository first), passed through surefire").isNotBlank().doesNotContain("${");

        var sums = Path.of(tail.split(",")[0], "SHA256SUMS");

        assertThat(sums).as("the frozen SHA256SUMS").isRegularFile();
        assertThat(differing(testClasspath(), lines(sums))).isEmpty();
    }

    @Test
    void theTestClasspath_carriesPragmaticaJars_soTheCheckIsNotVacuous() {
        assertThat(testClasspath().stream().filter(entry -> entry.contains(REPOSITORY_MARK)).toList()).isNotEmpty();
    }

    @Test
    void aJarOfAnotherBuildInTheSeed_isReported() throws IOException {
        var jar = jar("core/1.0.0-rc5/core-1.0.0-rc5.jar", "another build");
        var frozen = Set.of(sha(jar.bytes) + "  " + jar.relative);

        assertThat(differing(List.of(jar.path.toString()), frozen)).isEmpty();

        var otherBuild = jar("core/1.0.0-rc5/core-1.0.0-rc5.jar", "a different build");

        assertThat(differing(List.of(otherBuild.path.toString()), frozen)).hasSize(1)
                                                                          .first()
                                                                          .asString()
                                                                          .contains(otherBuild.relative);
    }

    @Test
    void aJarWithTheFrozenHashAtAnotherPath_isReported() throws IOException {
        var jar = jar("core/1.0.0-rc5/core-1.0.0-rc5.jar", "same bytes");
        var frozen = Set.of(sha(jar.bytes) + "  org/pragmatica-lite/core/1.0.0-rc4/core-1.0.0-rc4.jar");

        assertThat(differing(List.of(jar.path.toString()), frozen)).hasSize(1);
    }

    private record Seeded(Path path, String relative, byte[] bytes) {}

    private Seeded jar(String relative, String content) throws IOException {
        var path = directory.resolve("repo" + REPOSITORY_MARK + relative);
        var bytes = content.getBytes();

        Files.createDirectories(path.getParent());
        Files.write(path, bytes);

        return new Seeded(path, "org/pragmatica-lite/" + relative, bytes);
    }

    /// The entries of the classpath the tests run on: surefire's `surefire.test.class.path` when it set one, else `java.class.path`.
    private static List<String> testClasspath() {
        return Arrays.asList(System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"))
                                   .split(File.pathSeparator));
    }

    /// The pragmatica jars of `classpath` that have no line with their hash and repository-relative path in `frozen`.
    private static List<String> differing(List<String> classpath, Set<String> frozen) {
        return classpath.stream()
                        .filter(entry -> entry.contains(REPOSITORY_MARK))
                        .filter(entry -> !frozen.contains(sha(read(entry)) + "  " + relative(entry)))
                        .map(entry -> "NOT FROZEN: " + relative(entry))
                        .toList();
    }

    private static String relative(String entry) {
        return "org/pragmatica-lite/" + entry.substring(entry.indexOf(REPOSITORY_MARK) + REPOSITORY_MARK.length());
    }

    private static Set<String> lines(Path sums) throws IOException {
        try (var stream = Files.lines(sums)) {
            return stream.collect(Collectors.toSet());
        }
    }

    private static byte[] read(String entry) {
        try {
            return Files.readAllBytes(Path.of(entry));
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + entry, e);
        }
    }

    private static String sha(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
