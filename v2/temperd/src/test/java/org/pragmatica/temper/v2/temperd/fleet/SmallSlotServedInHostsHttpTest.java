package org.pragmatica.temper.v2.temperd.fleet;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper hosts` with the small slot: the switch of a host, and the jobs that run in its slot.
class SmallSlotServedInHostsHttpTest extends FleetTestBase {
    private static final String HOST = "h1";

    @Test
    void aHostWithoutTheSwitch_hasNoNewKey() throws Exception {
        insertHost(HOST, 1, 100);

        assertThat(absent(host(HOST), "small_slot")).isTrue();
        assertThat(absent(host(HOST), "slot_jobs")).isTrue();
    }

    @Test
    void theSwitch_andTheSlotJobs_areServed_andAJobOfTenMinutesIsOver() throws Exception {
        insertHost(HOST, 1, 100);
        sql("UPDATE hosts SET small_slot = true");
        running("slot00000001", 120, true);
        running("slot00000002", 660, true);
        running("main00000001", 660, false);

        var served = host(HOST);

        assertThat(served.path("small_slot").asBoolean()).isTrue();
        assertThat(served.path("slot_jobs")).hasSize(2);
        assertThat(job(served.path("slot_jobs"), "slot00000001").path("started").asString()).isNotBlank();
        assertThat(absent(job(served.path("slot_jobs"), "slot00000001"), "over")).isTrue();
        assertThat(job(served.path("slot_jobs"), "slot00000002").path("over").asBoolean()).isTrue();
    }

    private void running(String id, long secondsAgo, boolean slot) throws Exception {
        var since = UtcInstant.utcInstant(Instant.now().minusSeconds(secondsAgo)).unwrap();

        insertTicket(id, 1, secondsAgo, TicketState.Running.running(HostName.hostName(HOST).unwrap(), 1, false, Option.some(since), slot));
    }

    private static JsonNode job(JsonNode jobs, String id) {
        for (var job : jobs) {
            if (id.equals(job.path("id").asString())) {
                return job;
            }
        }
        throw new AssertionError("no job " + id + " in " + jobs);
    }
}
