package org.pragmatica.temper.v2.temperd.agents;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-QUEUE-CONVOY (v2), G-S4: the age of a free slot is a stored time. Breaking input: three polls of one host, free 0, then 1, then 1: the release time
/// is stored by the poll that first showed more free than the poll before, and a poll that shows no more free keeps it (a host that keeps polling
/// with its slot free does not renew the slot's age). The alarm reads this stored time (`Alarms`, `slot-unfilled`).
class SlotReleaseStoredAtThePollHttpTest extends AgentsTestBase {
    private static final String RELEASED = "SELECT report->>'released_at' FROM hosts WHERE name = '" + HOST_A + "'";

    @Test
    void releasedAt_movesWithAPollThatShowsMoreFree_andStaysWhileThePollsKeepTheSameFree() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);

        post(HOST_A, pollFree(1, 0, List.of()));
        var first = Instant.parse(query(RELEASED));
        Thread.sleep(50);
        post(HOST_A, pollFree(1, 1, List.of()));
        var released = Instant.parse(query(RELEASED));
        Thread.sleep(50);
        post(HOST_A, pollFree(1, 1, List.of()));

        assertThat(released).isAfter(first);
        assertThat(Instant.parse(query(RELEASED))).isEqualTo(released);
    }
}
