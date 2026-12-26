package org.pragmatica.temper.v2.temperd.admin;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The slot mark of a ticket is in its state: an accept, a cancel request and a controller restart keep it.
class SlotMarkSurvivesHttpTest extends AdminTestBase {
    private static final String TICKET = "slot00000001";
    private static final String MARK = "SELECT state || '/' || coalesce(state_detail->>'slot', 'none') FROM tickets WHERE id = '" + TICKET + "'";

    @Test
    void theMark_survivesAccept_cancelRequest_andRestart() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(TICKET, "OFFERED", offered(HOST_A, 1, 1).replace("}", ",\"slot\":true}"), 1);

        assertThat(poll(HOST_A, poll(1, List.of(accepted(TICKET, 1)))).statusCode()).isEqualTo(200);
        assertThat(query(MARK)).isEqualTo("RUNNING/true");

        assertThat(admin("/api/v1/admin/tickets/" + TICKET + "/cancel?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query(MARK)).isEqualTo("RUNNING/true");

        restart();
        assertThat(poll(HOST_A, poll(1, List.of(accepted(TICKET, 1)))).statusCode()).isEqualTo(200);
        assertThat(query(MARK)).isEqualTo("RUNNING/true");
    }
}
