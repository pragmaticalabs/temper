package org.pragmatica.temper.v2.ops;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Every child process of this module is started by `HermeticProcess.start`: one start outside it can hold a file open that another test is
/// about to execute ("Text file busy").
class HermeticProcessTest {
    private static final Path SOURCES = Path.of("src", "test", "java");
    /// `.start()` on a call chain or on a variable named like a process builder; a thread's or a server's start is not one.
    private static final Pattern DIRECT_START = Pattern.compile("(?:\\)|\\b(?:b|pb|\\w*[bB]uilder))\\s*\\.start\\(\\)");

    @Test
    void noTestStartsAProcessOnItsOwn() throws IOException {
        try (var files = Files.walk(SOURCES)) {
            assertThat(files.filter(file -> file.toString().endsWith(".java"))
                            .filter(file -> !file.endsWith("HermeticProcess.java"))
                            .filter(HermeticProcessTest::startsDirectly)).isEmpty();
        }
    }

    private static boolean startsDirectly(Path file) {
        try {
            return DIRECT_START.matcher(Files.readString(file)).find();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
