package org.pragmatica.temper.v2.temperd.admin;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// `host-closed` and `host-idle` read the stored time since which a host holds no job. Breaking input: a drain or an undrain that writes only the state, so the
/// next poll carries on with the time counted in the state before, and a host drained a minute ago is reported as one somebody forgot.
class IdleTimeStartsAgainAtDrainAndUndrainHttpTest extends AdminTestBase {
    private static final String IDLE = "SELECT coalesce(report->>'idle_since', 'none') FROM hosts WHERE name = '" + HOST_A + "'";

    @Test
    void aDrainAndAnUndrain_clearTheStoredTime_andAClosedHostsPollStartsIt() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        poll(HOST_A, poll(1, List.of()));
        assertThat(query(IDLE)).as("open and idle").isNotEqualTo("none");

        assertThat(admin("/api/v1/hosts/" + HOST_A + "/drain?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query(IDLE)).as("drained").isEqualTo("none");

        poll(HOST_A, poll(1, List.of()));
        assertThat(query(IDLE)).as("closed and idle").isNotEqualTo("none");

        assertThat(admin("/api/v1/hosts/" + HOST_A + "/undrain?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query(IDLE)).as("opened").isEqualTo("none");
    }

    @Test
    void aHostThatNeverPolled_canBeDrained() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);

        assertThat(admin("/api/v1/hosts/" + HOST_A + "/drain?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query("SELECT state FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("DRAINING");
    }
}
