package org.pragmatica.temper.v2.temperd.admin;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// #576: `temper admin booking <mode>`, with the permission and the log row of the lane priority's act.
class BookingActHttpTest extends AdminTestBase {
    private static final String ROW = "SELECT mode || '/' || coalesce(off_cause, 'none') FROM booking_mode";

    @Test
    void booking_writesTheMode_andOneActRow() throws Exception {
        assertThat(admin("/api/v1/admin/booking/on?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);

        assertThat(query(ROW)).isEqualTo("on/none");
        assertThat(query("SELECT verb || '/' || target || '/' || key_name || '/' || cause FROM admin_acts"))
            .isEqualTo("booking/on/" + OPS + "/ours");
    }

    @Test
    void booking_setAgain_clearsTheCauseOfASwitchOff() throws Exception {
        sql("INSERT INTO booking_mode(mode, set_at, off_cause) VALUES ('off', now() - interval '1 hour', 'kills')");

        assertThat(admin("/api/v1/admin/booking/on?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);

        assertThat(query(ROW)).isEqualTo("on/none");
        assertThat(query("SELECT (set_at > now() - interval '1 minute')::text FROM booking_mode")).isEqualTo("true");
    }

    @Test
    void booking_unknownMode_isRefused_andChangesNothing() throws Exception {
        assertThat(admin("/api/v1/admin/booking/maybe?cause=ours", OPS_KEY).statusCode()).isEqualTo(400);
        assertThat(admin("/api/v1/admin/booking/on", OPS_KEY).statusCode()).as("without a cause").isEqualTo(400);

        assertThat(query("SELECT count(*)::text FROM booking_mode")).isEqualTo("0");
        assertThat(actCount()).isEqualTo("0");
    }

    @Test
    void booking_byACallerWithoutTheAdminRole_isRefused_likeThePrioAct() throws Exception {
        var prio = admin("/api/v1/lanes/soak/prio?prio=1&cause=ours", SUBMIT_KEY).statusCode();

        assertThat(prio).isEqualTo(403);
        assertThat(admin("/api/v1/admin/booking/on?cause=ours", SUBMIT_KEY).statusCode()).isEqualTo(prio);
        assertThat(query("SELECT count(*)::text FROM booking_mode")).isEqualTo("0");
    }

    @Test
    void theMode_survivesARestartOfTheController() throws Exception {
        assertThat(admin("/api/v1/admin/booking/on?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);

        restart();

        assertThat(query(ROW)).isEqualTo("on/none");
        assertThat(admin("/api/v1/admin/booking/shadow?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query(ROW)).isEqualTo("shadow/none");
    }
}
