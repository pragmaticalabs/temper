package org.pragmatica.temper.v2.temperd.fleet;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// O-1224: `temper hosts` shows which host is overbooked and by how much; a host without a pair shows none.
class OverbookServedInHostsHttpTest extends FleetTestBase {
    @Test
    void hosts_showThePair_ofTheHostThatHasOne() throws Exception {
        insertHost(HOST_A, 1, 1000);
        insertHost(HOST_B, 1, 1000);
        sql("UPDATE hosts SET overbook_percent = 150, overbook_jobs = 6 WHERE name = '" + HOST_A + "'");

        assertThat(host(HOST_A).path("overbook_percent").asInt()).isEqualTo(150);
        assertThat(host(HOST_A).path("overbook_jobs").asInt()).isEqualTo(6);
        assertThat(absent(host(HOST_B), "overbook_percent")).isTrue();
        assertThat(absent(host(HOST_B), "overbook_jobs")).isTrue();
    }
}
