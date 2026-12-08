package org.pragmatica.temper.v2.temperd.fleet;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;

/// Design section 9, "The alarms, one list" (S3.md `AlarmsListTest`): `GET /api/v1/alarms` computes the list from rows on every
/// read. Breaking input per alarm: a silent host (`host-stale`), an agent's local alarm, a revoked held id, a `WAITING` ticket after
/// a refused offer, a budget above every ACTIVE host (`budget-exceeds-fleet`). Each closes when the row stops holding its
/// condition (nothing is stored), and a quiet fleet has none. Not covered here: `side-by-side-overdue` (no `cutover_started_at` row
/// exists on this branch) and `owner-gate-open` (the CLI's).
class AlarmsListTest extends FleetTestBase {
    @Test
    void aQuietFleet_hasNoAlarms() throws Exception {
        insertHost(HOST_A, 5, 1000);
        insertTicket("t00000000001", 10, 10, Waiting.waiting());

        assertThat(alarmIds()).isEmpty();
    }

    @Test
    void everyAlarmOfTheList_isOpenWhileItsRowHoldsTheCondition() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 300, 1000);
        insertHost(HOST_B, "ACTIVE", 5, 1000, List.of("reserve-low"), List.of("held00000001"), null);
        insertTicket("refused00000", 10, 10, Waiting.waitingAfterRefusal("no-room", UtcInstant.utcInstant(Instant.now()).unwrap()));
        insertTicket("huge00000000", 5000, 20, Waiting.waiting());

        assertThat(alarmIds()).containsExactlyInAnyOrder("host-stale(host-a)",
                                                         "reserve-low(host-b)",
                                                         "revoked-held(held00000001)",
                                                         "offer-refused(refused00000)",
                                                         "budget-exceeds-fleet(huge00000000)");
    }

    @Test
    void anAlarm_closesWhenItsConditionEnds() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 300, 1000);
        insertTicket("huge00000000", 5000, 20, Waiting.waiting());
        assertThat(alarmIds()).containsExactlyInAnyOrder("host-stale(host-a)", "budget-exceeds-fleet(huge00000000)");

        sql("UPDATE hosts SET last_poll = now() WHERE name = 'host-a'");
        sql("UPDATE tickets SET budget = 10 WHERE id = 'huge00000000'");

        assertThat(alarmIds()).isEmpty();
    }

    @Test
    void theAlarmsRead_servesTheNameAndTheSubject() throws Exception {
        controllerStartedAgo(3600);
        insertHost(HOST_A, 300, 1000);

        var entry = json(get("/api/v1/alarms", SUBMIT_KEY).body()).get(0);

        assertThat(entry.path("id").asString()).isEqualTo("host-stale(host-a)");
        assertThat(entry.path("name").asString()).isEqualTo("host-stale");
        assertThat(entry.path("subject").asString()).isEqualTo("host-a");
    }
}
