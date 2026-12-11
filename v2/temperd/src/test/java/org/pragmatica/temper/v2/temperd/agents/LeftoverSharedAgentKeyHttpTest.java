package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// CTO 2026-12-10 (R3): with `[api_keys.agent]` dropped from the shipped terra.toml, the old shared key still in an unrotated temperd.env
/// (`TERRA_API_KEYS__AGENT__KEY` and no `__ROLES`) is an entry named `agent` with Terra's default role, not `agent`. Its poll is refused
/// and registers no host. The section with a key and no `roles` line stands in for that environment-only entry (see [PerHostAgentKeyHttpTest]).
class LeftoverSharedAgentKeyHttpTest extends AgentsTestBase {
    @Override
    String moreKeys() {
        return keySection("agent", "");
    }

    @Test
    void poll_withTheOldSharedKeyAndNoRoles_isRefusedAndRegistersNoHost() throws Exception {
        var response = post("agent", poll(0, List.of()));

        assertThat(response.statusCode()).as("the poll of the leftover shared key: %s", response.body()).isEqualTo(403);
        assertThat(query("SELECT count(*) FROM hosts")).as("hosts registered by a refused poll").isEqualTo("0");
    }
}
