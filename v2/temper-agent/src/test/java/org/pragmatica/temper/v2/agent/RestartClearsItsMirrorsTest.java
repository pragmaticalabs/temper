package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#568 WP2: the locks a killed git left in a mirror are gone before the first poll.
class RestartClearsItsMirrorsTest {
    @TempDir
    Path root;
    @TempDir
    Path state;

    @ParameterizedTest
    @ValueSource(strings = {"HEAD.lock", "packed-refs.lock", "shallow.lock", "objects/maintenance.lock", "refs/heads/main.lock",
                            "refs/srcb/0123456789abcdef.lock"})
    void aPlantedLock_isGoneBeforeTheFirstPoll(String name) throws IOException {
        try (var host = new StartPathFixture(root)) {
            var lock = host.root().resolve("state/mirror/pragmaticalabs/temper.git").resolve(name);

            Files.createDirectories(lock.getParent());
            Files.writeString(lock, "");
            host.wiring(state, AgentSeams::withScopedGit);
            assertThat(lock).doesNotExist();
        }
    }
}
