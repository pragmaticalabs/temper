package org.pragmatica.temper.v2.temperd.admin;

import java.sql.SQLException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.temperd.LockWaits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// O-1224: `temper admin overbook <host> <percent> <jobs>` and `... off`. The pair is on the owner's shared machines, so what is refused must
/// be refused before any write, and `off` must work whatever the host's state or size.
class OverbookActHttpTest extends AdminTestBase {
    private static final String PAIR = "SELECT coalesce(overbook_percent::text, 'none') || '/' || coalesce(overbook_jobs::text, 'none') FROM hosts WHERE name = '"
                                     + HOST_A + "'";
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

    private void overbooked() throws SQLException {
        sql("UPDATE hosts SET overbook_percent = 150, overbook_jobs = 6 WHERE name = '" + HOST_A + "'");
    }

    private static String path(String query) {
        return "/api/v1/hosts/" + HOST_A + "/overbook?" + query;
    }

    @Test
    void overbook_writesThePair_andOneActRowWithTheValues() throws Exception {
        var answer = admin(path("percent=150&jobs=6&cause=ours"), OPS_KEY);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        assertThat(answer.body()).contains("\"outcome\":\"150 6\"");
        assertThat(query(PAIR)).isEqualTo("150/6");
        assertThat(query(ACTS)).isEqualTo("overbook|" + HOST_A + " 150 6|" + OPS + "|ours");
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE,21474836480", "DRAINING,21474836480", "RETIRED,21474836480", "ACTIVE,11811160064", "NEW,0"})
    void off_clearsThePair_ofAnyKnownHost(String state, long hNominal) throws Exception {
        overbooked();
        nominal(hNominal);
        sql("UPDATE hosts SET state = '" + state + "'");

        var answer = admin(path("percent=off&cause=ours"), OPS_KEY);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        assertThat(query(PAIR)).isEqualTo("none/none");
        assertThat(query(ACTS)).isEqualTo("overbook|" + HOST_A + " off|" + OPS + "|ours");
    }

    @ParameterizedTest
    @CsvSource({"99,6", "176,6", "150,0", "150,13", "4294967446,6", "150,4294967302"})
    void outOfRange_isRefusedWithTheBounds_andChangesNothing(String percent, String jobs) throws Exception {
        refused(path("percent=" + percent + "&jobs=" + jobs + "&cause=ours"), 400, "only 100 to 175 percent and 1 to 12 jobs");
    }

    @ParameterizedTest
    @CsvSource({"21474836479", "11811160064", "0"})
    void belowTheFloor_isRefusedByName_andChangesNothing(long hNominal) throws Exception {
        nominal(hNominal);

        refused(path("percent=150&jobs=6&cause=ours"), 409, "Host " + HOST_A + " has " + hNominal + " bytes for jobs: below 20 GiB");
    }

    @Test
    void aRetiredHost_isRefused_andChangesNothing() throws Exception {
        sql("UPDATE hosts SET state = 'RETIRED'");

        refused(path("percent=150&jobs=6&cause=ours"), 409, "Host " + HOST_A + ": no overbook from its state");
    }

    /// A call that forgot a value must never switch a host off, nor half of it on.
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"jobs=6&cause=ours|Bad percent",
                                         "percent=&jobs=6&cause=ours|Bad percent",
                                         "cause=ours|Bad percent",
                                         "percent=many&jobs=6&cause=ours|Bad percent",
                                         "percent=150&cause=ours|Bad jobs",
                                         "percent=150&jobs=&cause=ours|Bad jobs",
                                         "percent=off&jobs=6&cause=ours|Bad jobs",
                                         "percent=150&jobs=6|Bad cause",
                                         "percent=off|Bad cause"})
    void aMissingOrUnreadableValue_isRefusedByName_andNeverReadAsOff(String query, String named) throws Exception {
        overbooked();

        refused(path(query), 400, named);
        assertThat(query(PAIR)).isEqualTo("150/6");
    }

    @Test
    void anUnknownHost_is404_byName() throws Exception {
        refused("/api/v1/hosts/nobody/overbook?percent=150&jobs=6&cause=ours", 404, "No host nobody");
        refused("/api/v1/hosts/nobody/overbook?percent=off&cause=ours", 404, "No host nobody");
    }

    /// The CLI prints the `detail` of the problem, so the text has to be there and not only in the title.
    private void refused(String path, int status, String text) throws Exception {
        var before = tables();
        var answer = admin(path, OPS_KEY);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(status);
        assertThat(detail(answer.body())).contains(text);
        assertThat(tables()).isEqualTo(before);
        assertThat(actCount()).isEqualTo("0");
    }

    private static String detail(String body) {
        var from = body.indexOf("\"detail\":\"");

        return from < 0
               ? "no detail in " + body
               : body.substring(from, body.indexOf('"', from + 10));
    }

    @Test
    void aCallerWithoutTheAdminRole_isRefused() throws Exception {
        overbooked();

        assertThat(admin(path("percent=off&cause=ours"), SUBMIT_KEY).statusCode()).isEqualTo(403);
        assertThat(query(PAIR)).isEqualTo("150/6");
    }

    @Test
    void theEffect_andItsActRow_areOneTransaction() throws Exception {
        sql("ALTER TABLE admin_acts ADD CONSTRAINT no_overbook_row CHECK (verb <> 'overbook')");

        assertThat(admin(path("percent=150&jobs=6&cause=ours"), OPS_KEY).statusCode()).isGreaterThanOrEqualTo(500);
        assertThat(query(PAIR)).as("no log row, no effect").isEqualTo("none/none");
    }

    /// The host is judged under its row lock: a retire that commits while the act waits is seen.
    @Test
    void theAct_judgesTheHostAsTheLockGivesIt() throws Exception {
        try (var held = holdHosts()) {
            var pending = adminLater(path("percent=150&jobs=6&cause=ours"), OPS_KEY);

            LockWaits.awaitBlockedBy(jdbcUrl(), LockWaits.backendOf(held));
            try (var handle = held.createStatement()) {
                handle.execute("UPDATE hosts SET state = 'RETIRED'");
            }
            held.commit();
            assertThat(pending.join().statusCode()).isEqualTo(409);
        }
        assertThat(query(PAIR)).isEqualTo("none/none");
    }

    @Test
    void retireAndReadmit_keepThePair() throws Exception {
        overbooked();

        assertThat(admin("/api/v1/hosts/" + HOST_A + "/retire?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query(PAIR)).isEqualTo("150/6");
        assertThat(admin("/api/v1/hosts/" + HOST_A + "/readmit?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query(PAIR)).isEqualTo("150/6");
    }

    @ParameterizedTest
    @ValueSource(strings = {"overbook_percent = 150", "overbook_jobs = 6", "overbook_percent = 99, overbook_jobs = 6",
                            "overbook_percent = 176, overbook_jobs = 6", "overbook_percent = 150, overbook_jobs = 0",
                            "overbook_percent = 150, overbook_jobs = 13"})
    void theDatabase_refusesHalfAPair_andAValueOutOfBounds(String set) throws Exception {
        assertThat(query(PAIR)).isEqualTo("none/none");
        assertThatThrownBy(() -> sql("UPDATE hosts SET " + set)).isInstanceOf(SQLException.class).hasMessageContaining("violates check constraint");
    }

    @ParameterizedTest
    @CsvSource({"100,1", "175,12"})
    void theBoundsThemselves_areStored(int percent, int jobs) throws Exception {
        assertThat(admin(path("percent=" + percent + "&jobs=" + jobs + "&cause=ours"), OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(query(PAIR)).isEqualTo(percent + "/" + jobs);
    }
}
