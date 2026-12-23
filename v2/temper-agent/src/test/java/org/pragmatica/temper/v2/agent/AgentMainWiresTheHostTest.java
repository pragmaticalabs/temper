package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.HostBook;
import org.pragmatica.temper.v2.agent.adapter.HostPollSource;

import static org.assertj.core.api.Assertions.assertThat;

/// The entry point wires the production source and the production book, not the stand-ins WP7 left (deleted): a loop
/// assembled from the environment polls with `HostPollSource` and decides offers with `HostBook`.
class AgentMainWiresTheHostTest {
    @Test
    void assembledLoop_usesTheHostSourceAndTheHostBook(@TempDir Path home) {
        var loop = AgentMain.assemble(Map.of("TEMPER_AGENT_KEY", EntryFixtures.KEY_VALUE, "TEMPER_AGENT_HOST", "h", "HOME", home.toString(),
                                             "TEMPER_AGENT_UID", "1001", "TEMPER_AGENT_GIT_MAX", "536870912", "TEMPER_AGENT_JOB_SCRIPT", "/home/temper/.temper/agent/job.sh"), MountFixture.clean(home), AgentSeams.production()).unwrap();

        assertThat(loop.source()).isInstanceOf(HostPollSource.class);
        assertThat(loop.book()).isInstanceOf(HostBook.class);
    }
}
