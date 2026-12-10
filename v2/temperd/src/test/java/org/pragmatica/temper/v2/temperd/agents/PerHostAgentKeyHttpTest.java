package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// CTO 2026-12-10, per-host agent keys: the poll's host is the agent key's NAME, and nothing else. Enforcer: `AgentsRoutes.hostOf`.
/// The key name is the environment-safe form of the host id (`TERRA_API_KEYS__CLOUDBB_14__KEY` is the entry `cloudbb_14`, Terra lowercases
/// environment names): `_` stands for `-`, so a key minted for `cloudbb-14` polls as `cloudbb-14`, never as the controller's own host
/// and never as `agent`. A built-in key name (the retired shared `agent`, `tunnel`, `submit`, `admin`) is refused at the poll whatever its
/// roles, and the old shared key left in temperd.env after the shipped `[api_keys.agent]` section is gone (an entry with no `roles`, so
/// Terra's default role) is refused as well. The sections here stand in for temperd.env's environment-only entries: Terra reads the key
/// names from the environment layered over terra.toml (TerraConfiguration.host at 96f7df9ae661), so both spellings reach the same map.
class PerHostAgentKeyHttpTest extends AgentsTestBase {
    private static final String C14_KEY_NAME = "cloudbb_14";
    private static final String SHARED = "agent";

    @Override
    String moreKeys() {
        return keySection(C14_KEY_NAME, "agent") + keySection(SHARED, "agent") + keySection("tunnel", "agent");
    }

    @Test
    void poll_withTheKeyMintedForCloudbb14_registersHostCloudbb14Only() throws Exception {
        var response = post(C14_KEY_NAME, poll(0, List.of()));

        assertThat(response.statusCode()).as("the poll of the key named %s: %s", C14_KEY_NAME, response.body()).isEqualTo(200);
        assertThat(query("SELECT string_agg(name, ',' ORDER BY name) FROM hosts")).as("the hosts the poll registered")
                                                                                   .isEqualTo("cloudbb-14");
    }

    @Test
    void poll_withAKeyNamedAgent_isRefusedAndRegistersNoHost_evenWithTheAgentRole() throws Exception {
        var response = post(SHARED, poll(0, List.of()));

        assertThat(response.statusCode()).as("the poll of the key named agent (roles agent): %s", response.body()).isEqualTo(403);
        assertThat(query("SELECT count(*) FROM hosts")).as("hosts registered by a refused poll").isEqualTo("0");
    }

    @Test
    void poll_withABuiltInKeyName_isRefusedAndRegistersNoHost_evenWithTheAgentRole() throws Exception {
        var response = post("tunnel", poll(0, List.of()));

        assertThat(response.statusCode()).as("the poll of the key named tunnel (roles agent): %s", response.body()).isEqualTo(403);
        assertThat(query("SELECT count(*) FROM hosts")).as("hosts registered by a refused poll").isEqualTo("0");
    }

    @Test
    void recordUpload_withAKeyNamedAgent_isRefused() throws Exception {
        var response = uploadRecord(keyOf(SHARED), "shared000000", recordJson("shared000000", SHARED, 1, "v1"));

        assertThat(response.statusCode()).as("the record upload of the key named agent: %s", response.body()).isEqualTo(403);
    }
}
