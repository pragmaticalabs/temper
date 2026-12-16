package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// #381 (C-358-Q): Q has one source, the terms. No `q0` token remains in the ops/v2 sources or in the update.conf the update tests render; the one allowed line is temper-update's
/// RETIRED_KEYS tuple (marked RETIRED_KEY), which makes an earlier host's conf line harmless.
class NoQ0TokenTest {
    private static final Pattern TOKEN = Pattern.compile("(?i)(?<![A-Za-z0-9_])q0(?![A-Za-z0-9_])");
    private static final Path OPS = Path.of("..", "..", "ops", "v2").toAbsolutePath().normalize();
    private static final Path MKROOT = Path.of("src", "test", "resources", "update", "mkroot.sh").toAbsolutePath().normalize();

    @Test
    void noQ0TokenRemainsInOpsV2OrTheRenderedUpdateConf() throws IOException {
        var found = new ArrayList<String>();

        try (Stream<Path> files = Files.walk(OPS)) {
            // the frozen-* directories are history (a recorded rows set), not a source of q
            for (var f : (Iterable<Path>) files.filter(Files::isRegularFile).filter(x -> !x.toString().contains("/frozen-"))::iterator) {
                scan(f, found);
            }
        }

        scan(MKROOT, found);
        assertThat(found).as("<<q0 survives: derive q from the terms, never a second source>>").isEmpty();
    }

    private static void scan(Path f, ArrayList<String> found) throws IOException {
        var bytes = Files.readAllBytes(f);

        for (var b : bytes) {
            if (b == 0) {
                return;
            }
        }

        var lines = new String(bytes, StandardCharsets.UTF_8).split("\n", -1);

        for (var i = 0; i < lines.length; i++) {
            if (TOKEN.matcher(lines[i]).find() && !lines[i].contains("RETIRED_KEY")) {
                found.add(f.getFileName() + ":" + (i + 1));
            }
        }
    }
}
