package org.pragmatica.temper.v2.ops.setup;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// The images a new builder pulls (`IMAGES` in ops/v2/setup/builder.py) are a copy of the agent's `PinnedImage`: a builder without one of them fails its check
/// jobs, and one with another digest has the wrong image. What the program does with them is shown by CI's job `setup-builder`.
class SetupImagesTest {
    private static final Pattern DIGEST = Pattern.compile("sha256:[0-9a-f]{64}");
    private static final Path ROOT = Path.of("..", "..").toAbsolutePath().normalize();

    @Test
    void theImagesOfANewBuilderAreTheAgentsPinnedImages() throws Exception {
        var pinned = digests("v2/temper-agent/src/main/java/org/pragmatica/temper/v2/agent/unit/PinnedImage.java");

        assertThat(pinned).hasSize(2);
        assertThat(digests("ops/v2/setup/builder.py")).isEqualTo(pinned);
    }

    private static Set<String> digests(String file) throws Exception {
        return DIGEST.matcher(Files.readString(ROOT.resolve(file))).results().map(found -> found.group()).collect(Collectors.toSet());
    }
}
