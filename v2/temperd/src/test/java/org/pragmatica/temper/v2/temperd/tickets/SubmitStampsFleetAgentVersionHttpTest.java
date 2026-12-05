package org.pragmatica.temper.v2.temperd.tickets;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.HostPollSource;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V226-GUESSES, VR8's key is the version of the AGENT that produced the record, so the submitter does not supply it: the CLI's
/// body has no `agent_version`, and the controller keys the submit by the fleet's agent version (one version fleet-wide under the big
/// bang; the agent's own `HostPollSource.AGENT_VERSION` is that version, which this test pins against the controller's copy).
/// Breaking input: a submit body without the field, as the CLI writes it.
class SubmitStampsFleetAgentVersionHttpTest extends SubmitTestBase {
    @Test
    void submit_withoutAnAgentVersion_isAccepted_andItsKeyCarriesTheFleetAgentVersion() throws Exception {
        host("h1", "ACTIVE", 64, "now()");

        var body = body(raw(4), BUNDLE, Option.none());

        assertThat(body).as("the body the CLI sends").doesNotContain("agent_version");

        var answer = submitBody(body);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        assertThat(harness.queryString("SELECT dedup_key FROM tickets WHERE id = '" + idOf(answer) + "'")).contains(HostPollSource.AGENT_VERSION);
    }
}
