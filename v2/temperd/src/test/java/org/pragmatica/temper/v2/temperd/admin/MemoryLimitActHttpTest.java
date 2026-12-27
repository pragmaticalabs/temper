package org.pragmatica.temper.v2.temperd.admin;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper admin memory-limit <host> <GiB>|off`: kept in the controller and answered at every poll, so it needs no release and no visit to the host.
class MemoryLimitActHttpTest extends AdminTestBase {
    private static final String LIMIT = "SELECT coalesce(memory_limit::text, 'none') FROM hosts WHERE name = '" + HOST_A + "'";
    private static final String ACTS = "SELECT coalesce(string_agg(verb || '|' || target || '|' || key_name || '|' || cause, ';' ORDER BY acted_at), '') FROM admin_acts";

    @BeforeEach
    void aHost() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
    }

    private static String path(String query) {
        return "/api/v1/hosts/" + HOST_A + "/memory-limit?" + query;
    }

    @Test
    void aLimit_isStored_logged_andAnsweredToTheHostInBytes() throws Exception {
        var answer = admin(path("gib=64&cause=ours"), OPS_KEY);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        assertThat(query(LIMIT)).isEqualTo("68719476736");
        assertThat(query(ACTS)).isEqualTo("memory-limit|" + HOST_A + " 64 GiB|" + OPS + "|ours");
        assertThat(answer(poll(HOST_A, poll(1, List.of()))).hCtlOverride()).isEqualTo(Option.some(64L << 30));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "DRAINING", "RETIRED"})
    void off_takesTheLimitAway(String state) throws Exception {
        sql("UPDATE hosts SET memory_limit = 1, state = '" + state + "'");

        var answer = admin(path("gib=off&cause=ours"), OPS_KEY);

        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        assertThat(query(LIMIT)).isEqualTo("none");
    }

    @Test
    void withoutALimit_theAnswerStatesNone() throws Exception {
        assertThat(answer(poll(HOST_A, poll(1, List.of()))).hCtlOverride()).isEqualTo(Option.none());
    }

    @Test
    void aLimitForARetiredHost_isRefused() throws Exception {
        sql("UPDATE hosts SET state = 'RETIRED'");

        assertThat(admin(path("gib=64&cause=ours"), OPS_KEY).statusCode()).isEqualTo(409);
        assertThat(query(LIMIT)).isEqualTo("none");
        assertThat(query(ACTS)).isEmpty();
    }

    /// The first figure a host reports is kept as what it has: under a limit that would be the limit, for ever.
    @Test
    void aLimitBeforeTheHostReportedItsMemory_isRefused_andOffIsNot() throws Exception {
        sql("UPDATE hosts SET h_nominal = 0");

        var answer = admin(path("gib=64&cause=ours"), OPS_KEY);

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("has not reported its memory yet");
        assertThat(query(LIMIT)).isEqualTo("none");
        assertThat(admin(path("gib=off&cause=ours"), OPS_KEY).statusCode()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"gib=0&cause=ours", "gib=-1&cause=ours", "gib=4097&cause=ours", "gib=1.5&cause=ours", "cause=ours", "gib=64"})
    void aMalformedAct_isRefused(String query) throws Exception {
        assertThat(admin(path(query), OPS_KEY).statusCode()).isEqualTo(400);
        assertThat(query(LIMIT)).isEqualTo("none");
    }

    @Test
    void anUnknownHost_is404_andASubmitKeyIsForbidden() throws Exception {
        assertThat(admin("/api/v1/hosts/nosuch/memory-limit?gib=64&cause=ours", OPS_KEY).statusCode()).isEqualTo(404);
        assertThat(admin(path("gib=64&cause=ours"), SUBMIT_KEY).statusCode()).isEqualTo(403);
        assertThat(query(LIMIT)).isEqualTo("none");
    }
}
