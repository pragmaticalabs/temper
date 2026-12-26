package org.pragmatica.temper.v2.temperd.admin;

import java.sql.SQLException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper admin small-slot <host> on|off`: on is refused for a host that is retired or below 20 GiB; off works for every host that runs jobs.
class SmallSlotActHttpTest extends AdminTestBase {
    private static final String SWITCH = "SELECT coalesce(small_slot::text, 'none') FROM hosts WHERE name = '" + HOST_A + "'";
    private static final String ACTS = "SELECT coalesce(string_agg(verb || '|' || target || '|' || key_name || '|' || cause, ';' ORDER BY acted_at), '') FROM admin_acts";
    private static final long FLOOR = 20L << 30;

    @BeforeEach
    void aHostAtTheFloor() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        nominal(FLOOR);
    }

    private void nominal(long bytes) throws SQLException {
        sql("UPDATE hosts SET h_nominal = " + bytes + " WHERE name = '" + HOST_A + "'");
    }

    private static String path(String query) {
        return "/api/v1/hosts/" + HOST_A + "/small-slot?" + query;
    }

    @Test
    void on_setsTheSwitch_andWritesOneActRow() throws Exception {
        var answer = admin(path("set=on&cause=ours"), OPS_KEY);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        assertThat(query(SWITCH)).isEqualTo("true");
        assertThat(query(ACTS)).isEqualTo("small-slot|" + HOST_A + " on|" + OPS + "|ours");
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE,21474836480", "DRAINING,21474836480", "ACTIVE,11811160064", "DRAINING,0"})
    void off_clearsTheSwitch(String state, long hNominal) throws Exception {
        sql("UPDATE hosts SET small_slot = true, state = '" + state + "'");
        nominal(hNominal);

        var answer = admin(path("set=off&cause=ours"), OPS_KEY);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        assertThat(query(SWITCH)).isNotEqualTo("true");
        assertThat(query(ACTS)).isEqualTo("small-slot|" + HOST_A + " off|" + OPS + "|ours");
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE,21474836479", "ACTIVE,0", "RETIRED,21474836480"})
    void on_isRefused_andChangesNothing(String state, long hNominal) throws Exception {
        sql("UPDATE hosts SET state = '" + state + "'");
        nominal(hNominal);

        var answer = admin(path("set=on&cause=ours"), OPS_KEY);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(409);
        assertThat(query(SWITCH)).isEqualTo("none");
        assertThat(query(ACTS)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"set=maybe&cause=ours", "set=on"})
    void aMalformedAct_isRefused(String query) throws Exception {
        assertThat(admin(path(query), OPS_KEY).statusCode()).isEqualTo(400);
        assertThat(query(SWITCH)).isEqualTo("none");
    }

    @Test
    void anUnknownHost_is404() throws Exception {
        assertThat(admin("/api/v1/hosts/nosuch/small-slot?set=on&cause=ours", OPS_KEY).statusCode()).isEqualTo(404);
    }

    @Test
    void aSubmitKey_isForbidden() throws Exception {
        assertThat(admin(path("set=on&cause=ours"), SUBMIT_KEY).statusCode()).isEqualTo(403);
        assertThat(query(SWITCH)).isEqualTo("none");
    }
}
