package org.pragmatica.temper.v2.temperd.fleet;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 Invariant B, "Host silence is derived from `max(last_poll, controller_started_at)`", breaking input "a controller restart
/// longer than `T`": hosts whose last poll is an hour old (the controller was down) are not silent while the controller itself has
/// been up less than `T`; they turn `stale` only once it has been up past `T` without a poll. The same two hosts read stale when
/// the controller started long ago, so the start time is what keeps them quiet, not an absent check.
class ControllerRestartNotSilentTest extends FleetTestBase {
    @Test
    void hostsPolledAnHourAgo_areNotStale_rightAfterTheControllerStarted() throws Exception {
        insertHost(HOST_A, 3600, 1000);
        insertHost(HOST_B, 7200, 1000);
        controllerStartedAgo(10);

        assertThat(host(HOST_A).path("stale").asBoolean()).isFalse();
        assertThat(host(HOST_B).path("stale").asBoolean()).isFalse();
        assertThat(alarmIds()).isEmpty();
    }

    @Test
    void theSameHosts_areStale_whenTheControllerStartedBeforeT() throws Exception {
        insertHost(HOST_A, 3600, 1000);
        insertHost(HOST_B, 7200, 1000);
        controllerStartedAgo(120);

        assertThat(host(HOST_A).path("stale").asBoolean()).isTrue();
        assertThat(host(HOST_B).path("stale").asBoolean()).isTrue();
        assertThat(alarmIds()).containsExactlyInAnyOrder("host-stale(host-a)", "host-stale(host-b)");
    }
}
