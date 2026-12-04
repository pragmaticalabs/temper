package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.adapter.HostBook;
import org.pragmatica.temper.v2.agent.adapter.HostPollSource;
import org.pragmatica.temper.v2.agent.entry.Unwired;

import static org.assertj.core.api.Assertions.assertThat;

/// The entry point wires the production source and the production book, not the `Unwired` ones (the seams WP7 left): a loop
/// assembled from the environment polls with `HostPollSource` and decides offers with `HostBook`.
class AgentMainWiresTheHostTest {
    @Test
    void assembledLoop_usesTheHostSourceAndTheHostBook(@TempDir Path home) {
        var loop = AgentMain.assemble(Map.of("TEMPER_AGENT_KEY", EntryFixtures.KEY_VALUE, "TEMPER_AGENT_HOST", "h", "HOME", home.toString())).unwrap();

        assertThat(loop.source()).isInstanceOf(HostPollSource.class);
        assertThat(loop.book()).isInstanceOf(HostBook.class);
        assertThat(loop.book()).isNotInstanceOf(Unwired.NoBook.class);
    }
}
