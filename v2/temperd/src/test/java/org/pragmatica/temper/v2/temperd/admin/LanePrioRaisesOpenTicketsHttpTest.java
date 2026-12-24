package org.pragmatica.temper.v2.temperd.admin;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// #418: raising a lane reaches the tickets it already has in the queue. [#insertTicket] stamps priority 5.
class LanePrioRaisesOpenTicketsHttpTest extends AdminTestBase {
    @Test
    void raise_reachesTheLanesWaitingAndOfferedTickets() throws Exception {
        ticket("waiting00000", "WAITING", "{}", "soak");
        ticket("offered00000", "OFFERED", "{}", "soak");
        prio("soak", 10);
        assertThat(priority("waiting00000")).isEqualTo("10");
        assertThat(priority("offered00000")).isEqualTo("10");
    }

    @Test
    void raise_leavesStartedTicketsAndOtherLanesAlone() throws Exception {
        ticket("sealed000000", "SEALED", "{\"verdict\":\"CANCELLED\",\"at\":\"2026-12-03T10:00:00Z\"}", "soak");
        ticket("running00000", "RUNNING", running(HOST_A, 1), "soak");
        ticket("other0000000", "WAITING", "{}", "main");
        prio("soak", 10);
        assertThat(priority("sealed000000")).isEqualTo("5");
        assertThat(priority("running00000")).isEqualTo("5");
        assertThat(priority("other0000000")).isEqualTo("5");
    }

    @Test
    void lowerClass_leavesTheQueuedTicketsWhereTheyAre() throws Exception {
        ticket("waiting00000", "WAITING", "{}", "soak");
        prio("soak", 0);
        assertThat(priority("waiting00000")).isEqualTo("5");
    }

    @Test
    void raise_reachesAJobByItsParentLane_notByItsGroupLane() throws Exception {
        ticket("child0000000", "WAITING", "{}", "prove-abc");
        sql("UPDATE tickets SET parent = 'soak' WHERE id = 'child0000000'");
        prio("prove-abc", 20);
        assertThat(priority("child0000000")).as("a submit takes the parent's class").isEqualTo("5");
        prio("soak", 10);
        assertThat(priority("child0000000")).isEqualTo("10");
    }

    private void ticket(String id, String state, String detail, String lane) throws Exception {
        insertTicket(id, state, detail, 1);
        sql("UPDATE tickets SET lane = '" + lane + "' WHERE id = '" + id + "'");
    }

    private void prio(String lane, int value) throws Exception {
        assertThat(admin("/api/v1/lanes/" + lane + "/prio?prio=" + value + "&cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
    }

    private String priority(String id) throws Exception {
        return query("SELECT priority FROM tickets WHERE id = '" + id + "'");
    }
}
