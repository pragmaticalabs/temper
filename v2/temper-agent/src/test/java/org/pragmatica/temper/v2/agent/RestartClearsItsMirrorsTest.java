package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.protocol.poll.PollBody;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#568 WP2: the locks a killed git left in a mirror are gone before the first poll.
class RestartClearsItsMirrorsTest {
    @TempDir
    Path root;
    @TempDir
    Path state;
    @TempDir
    Path quiet;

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

    @Test
    void aMirrorThatCannotBeCleared_isAnAlarm_andTheAgentStarts() throws IOException {
        var sent = new ArrayList<PollBody>();

        try (var host = new StartPathFixture(root)) {
            var unknown = host.root().resolve("state/mirror/pragmaticalabs/temper.git/config.lock");

            Files.createDirectories(unknown.getParent());
            Files.writeString(unknown, "");
            host.loop(host.wiring(state, AgentSeams::withScopedGit), quiet, sent).pollOnce().unwrap();
            assertThat(unknown).exists();
        }
        assertThat(sent).flatExtracting(PollBody::localAlarms)
                        .anyMatch(alarm -> alarm.contains("was not cleared at the agent's start") && alarm.contains("config.lock"));
    }
}
