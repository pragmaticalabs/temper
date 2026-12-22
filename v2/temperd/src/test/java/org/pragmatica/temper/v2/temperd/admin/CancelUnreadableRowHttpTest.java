package org.pragmatica.temper.v2.temperd.admin;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// #556: a cancel would have to write a row this release cannot decode, so both cancel routes answer `409` naming the id and write
/// nothing.
class CancelUnreadableRowHttpTest extends AdminTestBase {
    @Test
    void cancel_adminRoute_unreadableRow_is409AndNothingIsWritten() throws Exception {
        arrangeUnreadable("cuadm0000000");
        var before = tables();

        var answer = admin("/api/v1/admin/tickets/cuadm0000000/cancel?cause=ours", OPS_KEY);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(409);
        assertThat(answer.body()).contains("not changed: cuadm0000000");
        assertThat(tables()).isEqualTo(before);
        assertThat(actCount()).isEqualTo("0");
    }

    @Test
    void cancel_laneRoute_unreadableRow_is409AndNothingIsWritten() throws Exception {
        arrangeUnreadable("culan0000000");
        var before = tables();

        var answer = admin("/api/v1/tickets/culan0000000/cancel?lane=lane-z", SUBMIT_KEY);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(409);
        assertThat(answer.body()).contains("not changed: culan0000000");
        assertThat(tables()).isEqualTo(before);
    }

    private void arrangeUnreadable(String id) throws Exception {
        insertTicket(id, "WAITING", "{}", 0);
        sql("UPDATE tickets SET lane = 'lane-z', spec = '{\"x\":1}'::jsonb WHERE id = '" + id + "'");
    }
}
