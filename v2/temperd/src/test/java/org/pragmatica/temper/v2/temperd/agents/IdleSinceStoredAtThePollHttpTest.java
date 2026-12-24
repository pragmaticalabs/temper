package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// `host-idle`: the time since which a host holds no job is a stored one, so an alarm read after a controller restart still knows it. Breaking input: two idle polls:
/// the first writes the time, the second must keep it, or a host that keeps polling never becomes idle for ten minutes.
class IdleSinceStoredAtThePollHttpTest extends AgentsTestBase {
    private static final String IDLE = "SELECT report->>'idle_since' FROM hosts WHERE name = '" + HOST_A + "'";

    @Test
    void idleSince_isWrittenByTheFirstIdlePoll_andKeptByTheNext() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);

        post(HOST_A, pollFree(1, 0, List.of()));
        var first = query(IDLE);
        Thread.sleep(50);
        post(HOST_A, pollFree(1, 0, List.of()));

        assertThat(first).isNotBlank();
        assertThat(query(IDLE)).isEqualTo(first);
    }
}
