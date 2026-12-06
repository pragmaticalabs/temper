package org.pragmatica.temper.v2.temperd.admin;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// C-S3-CANCEL as amended (CTO): the admin cancel bypasses the lane compare and the admin key is what authenticates it; the lane
/// compare binds every non-admin cancel. One ticket of lane `lane-z` meets both sides: the submit key naming another lane is `409`
/// and the row stays; the admin key, naming no lane, seals it; and the lane route with the right lane still cancels for the submit key.
class CancelLaneCompareBindsNonAdminHttpTest extends AdminTestBase {
    private static final String STATE = "SELECT state FROM tickets WHERE id = 'laned0000000'";

    @Test
    void cancel_nonAdminNamingAnotherLane_isRefusedWith409_andTheRowStays() throws Exception {
        insertLaned();
        assertThat(admin("/api/v1/tickets/laned0000000/cancel?lane=lane-other", SUBMIT_KEY).statusCode()).isEqualTo(409);
        assertThat(query(STATE)).isEqualTo("WAITING");
    }

    @Test
    void cancel_nonAdminNamingTheTicketsLane_sealsIt() throws Exception {
        insertLaned();
        assertThat(admin("/api/v1/tickets/laned0000000/cancel?lane=lane-z", SUBMIT_KEY).statusCode()).isEqualTo(200);
        assertThat(query(STATE)).isEqualTo("SEALED");
    }

    @Test
    void cancel_adminKeyNamingNoLane_sealsATicketOfAnyLane() throws Exception {
        insertLaned();
        assertThat(admin("/api/v1/admin/tickets/laned0000000/cancel?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query(STATE)).isEqualTo("SEALED");
    }

    @Test
    void cancel_adminRouteWithTheSubmitKey_isRefusedWith403_andTheRowStays() throws Exception {
        insertLaned();
        assertThat(admin("/api/v1/admin/tickets/laned0000000/cancel?cause=ours", SUBMIT_KEY).statusCode()).isEqualTo(403);
        assertThat(query(STATE)).isEqualTo("WAITING");
    }

    private void insertLaned() throws Exception {
        insertTicket("laned0000000", "WAITING", "{}", 0);
        sql("UPDATE tickets SET lane = 'lane-z' WHERE id = 'laned0000000'");
    }
}
