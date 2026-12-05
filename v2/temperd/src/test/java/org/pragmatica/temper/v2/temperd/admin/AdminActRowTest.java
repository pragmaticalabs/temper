package org.pragmatica.temper.v2.temperd.admin;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// S3 A1 invariant "Every admin act leaves one row" (design 3.2, L5), breaking inputs "an admin verb whose effect commits and whose
/// row does not; a call without `--cause`": each admin-role route writes exactly one `admin_acts` row `{at, verb, target, key,
/// cause}` in the transaction of its effect; a call without a valid `cause` is refused before any write (no state change, no row);
/// a refused transition or an unknown target writes no row; a failure of the row write rolls the effect back.
class AdminActRowTest extends AdminTestBase {
    private static final String LAST_ROW = "SELECT verb || '/' || target || '/' || key_name || '/' || cause || '/' || (acted_at > now() - interval '1 minute')"
                                         + " FROM admin_acts ORDER BY id DESC LIMIT 1";

    private static final List<String> ROUTES = List.of("/api/v1/hosts/" + HOST_A + "/drain",
                                                       "/api/v1/hosts/" + HOST_A + "/undrain",
                                                       "/api/v1/hosts/" + HOST_A + "/retire",
                                                       "/api/v1/hosts/" + HOST_A + "/readmit",
                                                       "/api/v1/admin/tickets/queued000000/cancel",
                                                       "/api/v1/lanes/soak/prio");

    @Test
    void everyAdminRoute_writesExactlyOneRowWithAtVerbTargetKeyAndCause() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("queued000000", "WAITING", "{}", 0);
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/drain?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(actCount()).isEqualTo("1");
        assertThat(query(LAST_ROW)).isEqualTo("drain/" + HOST_A + "/" + OPS + "/ours/true");
        assertThat(query("SELECT state FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("DRAINING");
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/undrain?cause=product", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(actCount()).isEqualTo("2");
        assertThat(query(LAST_ROW)).isEqualTo("undrain/" + HOST_A + "/" + OPS + "/product/true");
        assertThat(query("SELECT state FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("ACTIVE");
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/retire?cause=service", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(actCount()).isEqualTo("3");
        assertThat(query(LAST_ROW)).isEqualTo("retire/" + HOST_A + "/" + OPS + "/service/true");
        assertThat(query("SELECT state FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("RETIRED");
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/readmit?cause=ours", GATE_KEY).statusCode()).isEqualTo(200);
        assertThat(actCount()).isEqualTo("4");
        assertThat(query(LAST_ROW)).as("the key is the caller's: the other admin key's name")
                  .isEqualTo("readmit/" + HOST_A + "/" + GATE + "/ours/true");
        assertThat(query("SELECT state FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("NEW");
        assertThat(admin("/api/v1/admin/tickets/queued000000/cancel?cause=product", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(actCount()).isEqualTo("5");
        assertThat(query(LAST_ROW)).isEqualTo("cancel/queued000000/" + OPS + "/product/true");
        assertThat(query("SELECT state FROM tickets WHERE id = 'queued000000'")).isEqualTo("SEALED");
        assertThat(admin("/api/v1/lanes/soak/prio?prio=-100&cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(actCount()).isEqualTo("6");
        assertThat(query(LAST_ROW)).isEqualTo("prio/soak/" + OPS + "/ours/true");
        assertThat(query("SELECT priority FROM lane_prio WHERE lane = 'soak'")).isEqualTo("-100");
        assertThat(admin("/api/v1/lanes/soak/prio?prio=7&cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query("SELECT priority FROM lane_prio WHERE lane = 'soak'")).as("a second call replaces the class")
                  .isEqualTo("7");
        assertThat(actCount()).isEqualTo("7");
    }

    @Test
    void everyAdminRoute_withoutAValidCause_isRefusedBeforeAnyWrite() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("queued000000", "WAITING", "{}", 0);
        var before = tables();

        for (var route : ROUTES) {
            assertThat(admin(route + "?prio=-100", OPS_KEY).statusCode()).as(route + " without cause").isEqualTo(400);
            assertThat(admin(route + "?prio=-100&cause=", OPS_KEY).statusCode()).as(route + " with an empty cause")
                      .isEqualTo(400);
            assertThat(admin(route + "?prio=-100&cause=because", OPS_KEY).statusCode()).as(route
                                                                                          + " with an unknown cause")
                      .isEqualTo(400);
        }

        assertThat(tables()).as("no state change").isEqualTo(before);
        assertThat(actCount()).as("no row").isEqualTo("0");
    }

    @Test
    void lanePrio_withAPriorityThatIsNoInteger_isRefusedBeforeAnyWrite() throws Exception {
        assertThat(admin("/api/v1/lanes/soak/prio?cause=ours", OPS_KEY).statusCode()).isEqualTo(400);
        assertThat(admin("/api/v1/lanes/soak/prio?prio=high&cause=ours", OPS_KEY).statusCode()).isEqualTo(400);
        assertThat(query("SELECT count(*) FROM lane_prio")).isEqualTo("0");
        assertThat(actCount()).isEqualTo("0");
    }

    @Test
    void refusedTransitionOrUnknownTarget_changesNothingAndWritesNoRow() throws Exception {
        insertHost(HOST_A, "RETIRED", 1);
        insertTicket("sealed000000", "SEALED", "{\"verdict\":\"CANCELLED\",\"at\":\"2026-12-03T10:00:00Z\"}", 1);
        var before = tables();

        assertThat(admin("/api/v1/hosts/" + HOST_A + "/drain?cause=ours", OPS_KEY).statusCode()).as("drain of a retired host")
                  .isEqualTo(409);
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/retire?cause=ours", OPS_KEY).statusCode()).as("retire of a retired host")
                  .isEqualTo(409);
        assertThat(admin("/api/v1/hosts/nobody/retire?cause=ours", OPS_KEY).statusCode()).as("unknown host")
                  .isEqualTo(404);
        assertThat(admin("/api/v1/admin/tickets/sealed000000/cancel?cause=ours", OPS_KEY).statusCode()).as("cancel of a sealed ticket")
                  .isEqualTo(409);
        assertThat(admin("/api/v1/admin/tickets/nobody000000/cancel?cause=ours", OPS_KEY).statusCode()).as("unknown ticket")
                  .isEqualTo(404);
        assertThat(tables()).isEqualTo(before);
        assertThat(actCount()).isEqualTo("0");
    }

    @Test
    void rowWriteThatFails_rollsTheEffectBack() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("held00000000", "RUNNING", running(HOST_A, 1), 1);
        insertTicket("queued000000", "WAITING", "{}", 0);
        var before = tables();

        sql("CREATE FUNCTION refuse_act() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'admin_acts refuses'; END $$");
        sql("CREATE TRIGGER refuse_act BEFORE INSERT ON admin_acts FOR EACH ROW EXECUTE FUNCTION refuse_act()");
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/retire?cause=ours", OPS_KEY).statusCode()).isEqualTo(500);
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/drain?cause=ours", OPS_KEY).statusCode()).isEqualTo(500);
        assertThat(admin("/api/v1/admin/tickets/queued000000/cancel?cause=ours", OPS_KEY).statusCode()).isEqualTo(500);
        assertThat(admin("/api/v1/lanes/soak/prio?prio=3&cause=ours", OPS_KEY).statusCode()).isEqualTo(500);
        assertThat(tables()).as("host state, the retire's sealed ticket, the cancel and lane_prio all rolled back")
                  .isEqualTo(before);
        assertThat(actCount()).isEqualTo("0");
    }

    @Test
    void adminRoute_withAnyOtherRole_isRefusedWith403AndWritesNothing() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        var before = tables();

        assertThat(admin("/api/v1/hosts/" + HOST_A + "/retire?cause=ours", SUBMIT_KEY).statusCode()).isEqualTo(403);
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/retire?cause=ours", keyOf(HOST_A)).statusCode()).isEqualTo(403);
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/retire?cause=ours", "not-a-configured-key-0123456789abcdef").statusCode()).isEqualTo(401);
        assertThat(tables()).isEqualTo(before);
        assertThat(actCount()).isEqualTo("0");
    }
}
