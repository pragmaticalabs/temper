package org.pragmatica.temper.v2.cli;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// S5:55, G5: the CLI reads the controller's served verdict and never computes one. `VerdictRules` shares a jar with the wire
/// types, so a dependency check cannot see it; this scans the constant pool of every main class for the name. The scan is shown
/// able to fail: it finds the fixture class that names `VerdictRules`, and it refuses to pass over an empty class directory.
class CliNeverRecomputesTest {
    private static final byte[] RULES = "org/pragmatica/temper/v2/protocol/verdict/VerdictRules".getBytes(StandardCharsets.UTF_8);

    private static Path classesOf(Class<?> type) throws URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private static List<Path> classFiles(Path root) throws IOException {
        try (var files = Files.walk(root)) {
            return files.filter(path -> path.toString().endsWith(".class")).toList();
        }
    }

    private static boolean names(Path classFile) {
        try {
            return indexOf(Files.readAllBytes(classFile)) >= 0;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int indexOf(byte[] haystack) {
        for (int at = 0; at <= haystack.length - RULES.length; at++) {
            if (matchesAt(haystack, at)) {
                return at;
            }
        }

        return -1;
    }

    private static boolean matchesAt(byte[] haystack, int at) {
        for (int i = 0; i < RULES.length; i++) {
            if (haystack[at + i] != RULES[i]) {
                return false;
            }
        }

        return true;
    }

    @Test
    void noMainClass_namesVerdictRules() throws Exception {
        var classes = classFiles(classesOf(Cli.class));

        assertThat(classes).as("the scan found the CLI's classes").hasSizeGreaterThan(5);
        assertThat(classes.stream().filter(CliNeverRecomputesTest::names).toList()).isEmpty();
    }

    @Test
    void theScan_findsAClassThatNamesVerdictRules() throws Exception {
        var fixtures = classFiles(classesOf(CliNeverRecomputesTest.class)).stream()
                                                                         .filter(path -> path.getFileName().toString().startsWith("ReferencesVerdictRules"))
                                                                         .toList();

        assertThat(fixtures).hasSize(1);
        assertThat(names(fixtures.getFirst())).isTrue();
    }
}
