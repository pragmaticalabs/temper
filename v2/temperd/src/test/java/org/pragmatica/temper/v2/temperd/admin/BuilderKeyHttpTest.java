package org.pragmatica.temper.v2.temperd.admin;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.temperd.LockWaits;
import org.pragmatica.temper.v2.temperd.rows.TestHostKey;

import static org.assertj.core.api.Assertions.assertThat;


/// A machine becomes a builder with a one-time code and from then on uses its own key, which the controller checks for every request: a used,
/// expired or wrong code opens nothing, a retire or a new code ends the key at once, and a key acts only for the host it was enrolled for.
class BuilderKeyHttpTest extends AdminTestBase {
    private static final String HOST = "builder-1";
    private static final String KEY = TestHostKey.key(HOST);
    private static final String OTHER_KEY = HOST + "." + "a".repeat(64);
    private static final String CODES = "/api/v1/hosts/" + HOST + "/enrol-code?cause=ours";

    @Test
    void aCode_makesTheMachineABuilder_thatPollsWithItsOwnKey() throws Exception {
        assertThat(pollWithKey(KEY, poll(0, List.of())).statusCode()).as("before the enrolment").isEqualTo(401);
        assertThat(query("SELECT count(*) FROM hosts")).as("a refused poll registers no host").isEqualTo("0");

        assertThat(enrol(code(), KEY).statusCode()).isEqualTo(204);

        assertThat(pollWithKey(KEY, poll(0, List.of())).statusCode()).isEqualTo(200);
        assertThat(query("SELECT string_agg(name || '/' || state, ',') FROM hosts")).isEqualTo(HOST + "/DRAINING");
    }

    @Test
    void aCode_worksOnce_andTheRetryOfTheSameEnrolmentIsAnsweredTheSame() throws Exception {
        var code = code();

        assertThat(enrol(code, KEY).statusCode()).isEqualTo(204);
        assertThat(enrol(code, KEY).statusCode()).as("the retry after a lost answer").isEqualTo(204);
        assertThat(enrol(code, OTHER_KEY).statusCode()).as("a second machine with the same code").isEqualTo(403);
        assertThat(pollWithKey(OTHER_KEY, poll(0, List.of())).statusCode()).isEqualTo(401);
        assertThat(pollWithKey(KEY, poll(0, List.of())).statusCode()).isEqualTo(200);
    }

    @Test
    void anExpiredCode_aReplacedCode_andAWrongCode_areRefused() throws Exception {
        var replaced = code();
        var expired = code();

        assertThat(enrol(replaced, KEY).statusCode()).as("the code a newer one replaced").isEqualTo(403);
        assertThat(enrol(OTHER_KEY, KEY).statusCode()).as("a wrong code").isEqualTo(403);
        sql("UPDATE host_keys SET code_expires_at = now() - interval '1 second' WHERE host = '" + HOST + "'");
        assertThat(enrol(expired, KEY).statusCode()).as("the expired code").isEqualTo(403);
        assertThat(query("SELECT count(*) FROM host_keys WHERE host = '" + HOST + "' AND key_sha256 IS NOT NULL")).isEqualTo("0");
    }

    @Test
    void aBodyThatIsNoEnrolment_isRefusedWith400() throws Exception {
        var code = code();

        assertThat(enrolBody("{not json").statusCode()).isEqualTo(400);
        assertThat(enrolBody("{}").statusCode()).isEqualTo(400);
        assertThat(enrolBody("{\"code\":\"" + code + "\",\"key_sha256\":\"" + TestHostKey.sha256(KEY) + "\"}" + " ".repeat(1024)).statusCode())
            .as("a valid body over the size limit").isEqualTo(400);
        assertThat(enrolBody("{\"code\":\"" + code + "\",\"key_sha256\":\"short\"}").statusCode()).isEqualTo(400);
        assertThat(enrolBody("{\"code\":\"no-code\",\"key_sha256\":\"" + TestHostKey.sha256(KEY) + "\"}").statusCode()).isEqualTo(400);
        assertThat(enrol(code, KEY).statusCode()).as("the refused bodies did not spend the code").isEqualTo(204);
    }

    @Test
    void theCode_isShownOnce_andStoredOnlyAsAHash() throws Exception {
        var answer = admin(CODES, OPS_KEY);
        var code = codeOf(answer);

        assertThat(code).matches(HOST + "\\.[0-9a-f]{64}");
        assertThat(query("SELECT code_sha256 FROM host_keys WHERE host = '" + HOST + "'")).isEqualTo(TestHostKey.sha256(code));
        assertThat(query("SELECT string_agg(a::text, ' ') FROM admin_acts a")).contains("enrol-code", HOST)
                                                                              .doesNotContain(code.substring(HOST.length() + 1));
    }

    @Test
    void aCode_isRefusedForAHostInUse_andForAnyKeyButAnAdmins() throws Exception {
        for (var state : List.of("ACTIVE", "DRAINING", "RETIRED")) {
            sql("DELETE FROM hosts");
            insertHost(HOST_A, state, 1);
            assertThat(admin("/api/v1/hosts/" + HOST_A + "/enrol-code?cause=ours", OPS_KEY).statusCode()).as(state).isEqualTo(409);
        }
        assertThat(admin(CODES, SUBMIT_KEY).statusCode()).isEqualTo(403);
        assertThat(admin(CODES, keyOf(HOST_A)).statusCode()).isEqualTo(401);
        assertThat(admin("/api/v1/hosts/Not_A_Host/enrol-code?cause=ours", OPS_KEY).statusCode()).isEqualTo(400);
        assertThat(actCount()).isEqualTo("0");
        assertThat(query("SELECT count(*) FROM host_keys WHERE code_sha256 IS NOT NULL")).isEqualTo("0");
    }

    @Test
    void aNewCode_endsTheKeyOfAHostNotYetInUse() throws Exception {
        enrol(code(), KEY);
        assertThat(source(KEY).statusCode()).as("the key works").isEqualTo(404);

        var second = code();

        assertThat(source(KEY).statusCode()).as("the key a newer code replaced").isEqualTo(401);
        assertThat(enrol(second, OTHER_KEY).statusCode()).isEqualTo(204);
        assertThat(source(OTHER_KEY).statusCode()).isEqualTo(404);
    }

    /// The state a first poll leaves when it commits between a second code's check and its write.
    @Test
    void aRegisteredHostWithoutAKey_isGivenOneByANewCode_withoutARetire() throws Exception {
        insertHost(HOST, "ACTIVE", 1);

        assertThat(enrol(code(), KEY).statusCode()).isEqualTo(204);
        assertThat(source(KEY).statusCode()).isEqualTo(404);
        assertThat(admin(CODES, OPS_KEY).statusCode()).as("it holds a key now").isEqualTo(409);
    }

    /// The enrolment has written its key and not yet committed when the second code is asked for: the check waits for it and sees the key.
    @Test
    void aNewCodeForAHostInUse_waitsForTheEnrolmentUnderWay_andLeavesItsKey() throws Exception {
        insertHost(HOST, "ACTIVE", 1);
        code();

        try (var enrolment = DriverManager.getConnection(jdbcUrl()); var statement = enrolment.createStatement()) {
            enrolment.setAutoCommit(false);
            statement.executeUpdate("UPDATE host_keys SET key_sha256 = '" + TestHostKey.sha256(KEY) + "', code_sha256 = NULL, code_expires_at = NULL"
                                    + " WHERE host = '" + HOST + "'");
            var second = adminLater(CODES, OPS_KEY);

            LockWaits.awaitBlockedBy(jdbcUrl(), LockWaits.backendOf(enrolment));
            enrolment.commit();
            assertThat(second.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(409);
        }
        assertThat(source(KEY).statusCode()).as("the enrolled key still works").isEqualTo(404);
    }

    @Test
    void aRetire_endsEveryUseOfTheKeyAtOnce_andAReadmittedHostNeedsANewCode() throws Exception {
        enrol(code(), KEY);
        pollWithKey(KEY, poll(0, List.of()));
        assertThat(source(KEY).statusCode()).as("an unknown source, asked for with a valid key").isEqualTo(404);
        assertThat(admin("/api/v1/hosts/" + HOST + "/retire?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);

        assertThat(pollWithKey(KEY, poll(1, List.of())).statusCode()).isEqualTo(410);
        assertThat(source(KEY).statusCode()).isEqualTo(410);
        assertThat(record(KEY).statusCode()).isEqualTo(410);

        assertThat(admin("/api/v1/hosts/" + HOST + "/readmit?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);
        assertThat(pollWithKey(KEY, poll(1, List.of())).statusCode()).as("the old key after the readmit").isEqualTo(401);
        assertThat(enrol(code(), OTHER_KEY).statusCode()).isEqualTo(204);
        assertThat(pollWithKey(OTHER_KEY, poll(0, List.of())).statusCode()).isEqualTo(200);
        assertThat(pollWithKey(KEY, poll(0, List.of())).statusCode()).isEqualTo(401);
    }

    @Test
    void aKeyThatIsMissingMalformedOrAnotherHosts_opensNoBuilderRoute() throws Exception {
        var secretOfA = keyOf(HOST_A).substring(HOST_A.length());

        for (var key : List.of(SUBMIT_KEY, OPS_KEY, "x", HOST_B + secretOfA)) {
            assertThat(pollWithKey(key, poll(0, List.of())).statusCode()).as("poll").isEqualTo(401);
            assertThat(source(key).statusCode()).as("source").isEqualTo(401);
            assertThat(record(key).statusCode()).as("record").isEqualTo(401);
        }
        assertThat(send(request("/agent/v1/sources/" + "0".repeat(64)).GET()).statusCode()).as("no key at all").isEqualTo(401);
        assertThat(query("SELECT count(*) FROM hosts")).isEqualTo("0");
    }

    private String code() throws Exception {
        return codeOf(admin(CODES, OPS_KEY));
    }

    private static String codeOf(HttpResponse<String> answer) {
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);

        return ProtocolJson.mapper().readString(answer.body(), Admin.Acted.class).unwrap().outcome();
    }

    private HttpResponse<String> enrol(String code, String key) throws Exception {
        return enrolBody("{\"code\":\"" + code + "\",\"key_sha256\":\"" + TestHostKey.sha256(key) + "\"}");
    }

    /// The enrolment carries no key: the machine has none yet.
    private HttpResponse<String> enrolBody(String body) throws Exception {
        return send(request("/agent/v1/enrol").header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private HttpResponse<String> source(String key) throws Exception {
        return send(authorized(key, "/agent/v1/sources/" + "0".repeat(64)).GET());
    }

    private HttpResponse<String> record(String key) throws Exception {
        return send(authorized(key, "/agent/v1/records/nobody000000").PUT(HttpRequest.BodyPublishers.ofString("{}")));
    }
}
