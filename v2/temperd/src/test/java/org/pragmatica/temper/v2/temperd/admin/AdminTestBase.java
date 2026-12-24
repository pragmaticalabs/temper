package org.pragmatica.temper.v2.temperd.admin;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.temperd.agents.TestArchive;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.terra.http.TerraHttpServer;
import org.pragmatica.terra.launcher.TerraLaunchPlan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.pragmatica.lang.io.TimeSpan.timeSpan;
import static org.assertj.core.api.Assertions.assertThat;


/// The launch of the Admin HTTP tests: a Testcontainers `postgres:16-alpine`, the shipped `src/main/terra` copied to a directory with
/// test keys (two `admin`-role keys, `ops-admin` and `owner-gate`, so a test can tell whose name the log row carries; one
/// `agent`-role key per host, named by the host; one `submit`-role key), a schema per test, and helpers for rows, admin calls
/// and polls. The pattern is the Agents tests' base, which is package-private to its slice.
@Testcontainers
abstract class AdminTestBase {
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    static final String HOST_A = "host-a";
    static final String HOST_B = "host-b";
    static final String OPS = "ops-admin";
    static final String GATE = "owner-gate";
    static final String OPS_KEY = "test-admin-ops-key-0123456789abcdef01";
    static final String GATE_KEY = "test-admin-gate-key-0123456789abcdef0";
    static final String SUBMIT_KEY = "test-submit-key-0123456789abcdef0123";
    private static final String KEY_A = "test-agent-a-key-0123456789abcdef0123";
    private static final String KEY_B = "test-agent-b-key-0123456789abcdef0123";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @TempDir
    Path directory;

    private String baseUrl;
    private String schema;
    private String jdbcUrl;
    private TerraHttpServer server;

    @BeforeEach
    void launch() throws Exception {
        baseUrl = POSTGRES.getJdbcUrl() + "&user=" + POSTGRES.getUsername() + "&password=" + POSTGRES.getPassword();
        schema = "temperd_test_" + UUID.randomUUID().toString().replace("-", "");
        jdbcUrl = baseUrl + "&currentSchema=" + schema;
        execute(baseUrl, "CREATE SCHEMA " + schema);
        copy(Path.of("src/main/terra"), directory);
        Files.writeString(directory.resolve("terra.toml"),
                          """
                [http]
                port = 0
                security_mode = "api-key"

                [api_keys.%s]
                key = "%s"
                roles = ["admin"]
                authorization_role = "ADMIN"

                [api_keys.%s]
                key = "%s"
                roles = ["admin"]
                authorization_role = "ADMIN"

                [api_keys.%s]
                key = "%s"
                roles = ["agent"]
                authorization_role = "VIEWER"

                [api_keys.%s]
                key = "%s"
                roles = ["agent"]
                authorization_role = "VIEWER"

                [api_keys.submitter]
                key = "%s"
                roles = ["submit"]
                authorization_role = "VIEWER"
                """.formatted(OPS, OPS_KEY, GATE, GATE_KEY, HOST_A, KEY_A, HOST_B, KEY_B, SUBMIT_KEY));
        Files.writeString(directory.resolve("resources.toml"), "[database]\njdbc_url = \"" + jdbcUrl + "\"\n");
        start();
    }

    /// The controller stopped and started again over the same database, on a port of its own choice: every request reads the current number.
    void restart() throws Exception {
        close();
        start();
    }

    private void start() throws Exception {
        server = TerraLaunchPlan.load(directory)
                                .await(timeSpan(15).seconds())
                                .unwrap()
                                .start()
                                .await(timeSpan(60).seconds())
                                .unwrap();
    }

    void close() {
        if (server != null) {
            server.close().await(timeSpan(10).seconds()).unwrap();
        }
    }

    @AfterEach
    void closeAndDropTheSchema() throws Exception {
        close();
        execute(baseUrl, "DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }

    static String keyOf(String host) {
        return HOST_A.equals(host)
               ? KEY_A
               : KEY_B;
    }

    /// A plain `build` spec.
    static Spec spec() {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper",
                                          SHA,
                                          "build",
                                          List.of("verify"),
                                          List.of(),
                                          List.of(),
                                          Option.none(),
                                          1,
                                          false,
                                          List.of(),
                                          false,
                                          "host",
                                          Option.none()),
                          64L << 30)
                   .unwrap();
    }

    /// A `tickets` row of one plain build: `state` and `detail` (the `state_detail` JSON) as given, a queue deadline an hour away.
    void insertTicket(String id, String state, String detail, long lastSeq) throws Exception {
        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail)"
           + " VALUES ('" + id
           + "', '" + ProtocolJson.mapper().writeAsString(spec()).unwrap()
           + "'::jsonb, 5, now(), now() + interval '1 hour',"
           + " 1, 'source-sha256', " + lastSeq
           + ", '" + state
           + "', '" + detail
           + "'::jsonb)");
    }

    /// A `hosts` row; `epoch` 0 stores none (a `NEW` host).
    void insertHost(String name, String state, long epoch) throws Exception {
        sql("INSERT INTO hosts(name, state, h_nominal, epoch) VALUES ('" + name
           + "', '" + state
           + "', 1000, " + (epoch == 0
                            ? "NULL"
                            : String.valueOf(epoch))
           + ")");
    }

    /// `OFFERED(host, epoch, seq)` made now, as `state_detail`.
    static String offered(String host, long epoch, long seq) {
        return "{\"host\":\"" + host
             + "\",\"epoch\":" + epoch
             + ",\"seq\":" + seq
             + ",\"at\":\"" + Instant.now()
             + "\"}";
    }

    /// `RUNNING(host, epoch)` as `state_detail`.
    static String running(String host, long epoch) {
        return "{\"host\":\"" + host + "\",\"epoch\":" + epoch + "}";
    }

    /// A poll of the host holding `epoch` with `free` of `h` 100, reporting `accepted`.
    static PollBody poll(long epoch, List<Accepted> accepted) {
        return new PollBody(epoch,
                            "v1",
                            "terms",
                            100,
                            100,
                            0,
                            0,
                            0,
                            Partitions.partitions(0, 0, 0),
                            accepted,
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of());
    }

    static Accepted accepted(String id, long seq) {
        return Accepted.accepted(TicketId.fromWire(id), seq);
    }

    /// `POST /agent/v1/poll` from `host`'s key.
    HttpResponse<String> poll(String host, PollBody body) throws Exception {
        return send(authorized(keyOf(host),
                               "/agent/v1/poll").header("Content-Type", "application/json")
                              .POST(HttpRequest.BodyPublishers.ofString(ProtocolJson.mapper()
                                                                                    .writeAsString(body)
                                                                                    .unwrap())));
    }

    static AnswerBody answer(HttpResponse<String> response) {
        return ProtocolJson.mapper()
                           .readString(response.body(),
                                       AnswerBody.class)
                           .unwrap();
    }

    /// A `TicketRecord` of `host` on `epoch` as the agent uploads it (JSON): a refused record rewritten to name the host and the epoch.
    static String recordJson(String id, String host, long epoch) {
        var refusal = (SpecError.Refused) Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper",
                                                                     SHA,
                                                                     "build",
                                                                     List.of("verify", "-Dtest=X"),
                                                                     List.of(),
                                                                     List.of(),
                                                                     Option.none(),
                                                                     1,
                                                                     false,
                                                                     List.of(),
                                                                     false,
                                                                     "host",
                                                                     Option.none()),
                                                     64L << 30)
                                              .fold(cause -> cause, spec -> null);
        var json = ProtocolJson.mapper()
                               .writeAsString(TicketRecord.refused(TicketId.fromWire(id),
                                                                   refusal,
                                                                   "agent-1",
                                                                   UtcInstant.utcInstant("2026-12-02T10:00:00Z").unwrap()))
                               .unwrap();

        assertThat(json).contains("\"host\":\"\"", "\"epoch\":0");

        var named = json.replace("\"host\":\"\"", "\"host\":\"" + host + "\"")
                        .replace("\"epoch\":0", "\"epoch\":" + epoch);

        return named.substring(0, named.length() - 1) + ",\"archive\":{\"sha256\":\"" + TestArchive.sha256(TestArchive.archive())
               + "\",\"size\":" + TestArchive.archive().length + "}}";
    }

    /// The agent's statement `sealed[{id,hash}]` of `record` on `epoch`, as the poll leaves it (RP-B).
    void stateSealed(String host, long epoch, String id, String record) throws Exception {
        sql("UPDATE tickets SET sealed_hash = '" + hashOf(record) + "' WHERE id = '" + id + "'");
    }

    static String hashOf(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    /// `PUT /agent/v1/records/{id}` from `host`'s key (IB4: the record upload is a PUT).
    HttpResponse<String> upload(String host, String id, String record) throws Exception {
        return send(authorized(keyOf(host), "/agent/v1/records/" + id).PUT(HttpRequest.BodyPublishers.ofString("{\"record_b64\":\"" + Base64.getEncoder().encodeToString(record.getBytes(StandardCharsets.UTF_8))
                                                                                                              + "\",\"archive_b64\":\"" + Base64.getEncoder().encodeToString(TestArchive.archive()) + "\"}")));
    }

    /// An admin call from another thread, answered whenever the transaction gets its locks.
    CompletableFuture<HttpResponse<String>> adminLater(String path, String key) {
        return CompletableFuture.supplyAsync(() -> adminUnchecked(path, key));
    }

    private HttpResponse<String> adminUnchecked(String path, String key) {
        try {
            return admin(path, key);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    /// The JDBC URL the launched `temperd` and the test connections use: what `LockWaits` watches.
    String jdbcUrl() {
        return jdbcUrl;
    }

    /// A second connection holding every `hosts` row `FOR UPDATE` until [#release]: a transaction that needs those rows waits.
    Connection holdHosts() throws SQLException {
        var connection = DriverManager.getConnection(jdbcUrl);

        connection.setAutoCommit(false);
        try (var handle = connection.createStatement()) {
            handle.execute("SELECT name FROM hosts FOR UPDATE");
        }

        return connection;
    }

    /// A second connection holding `table` locked exclusively until it commits: a transaction that needs a row of it waits.
    Connection holdTable(String table) throws SQLException {
        var connection = DriverManager.getConnection(jdbcUrl);

        connection.setAutoCommit(false);
        try (var handle = connection.createStatement()) {
            handle.execute("LOCK TABLE " + table + " IN ACCESS EXCLUSIVE MODE");
        }

        return connection;
    }

    /// An admin call: `POST path` with `key`, no body.
    HttpResponse<String> admin(String path, String key) throws Exception {
        return send(authorized(key, path).POST(HttpRequest.BodyPublishers.noBody()));
    }

    private HttpRequest.Builder authorized(String key, String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path)).header("X-API-Key", key);
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    void sql(String statement) throws SQLException {
        execute(jdbcUrl, statement);
    }

    String query(String statement) throws SQLException {
        try (var connection = DriverManager.getConnection(jdbcUrl);
             var statementHandle = connection.createStatement();
             var rows = statementHandle.executeQuery(statement)) {
            return rows.next()
                   ? rows.getString(1)
                   : "";
        }
    }

    /// Every `tickets`, `hosts` and `lane_prio` row as one text: a call that must change nothing leaves this text as it was.
    String tables() throws SQLException {
        return query("SELECT (SELECT coalesce(string_agg(t::text, ';' ORDER BY id), '') FROM tickets t) || '|'"
                    + " || (SELECT coalesce(string_agg(h::text, ';' ORDER BY name), '') FROM hosts h) || '|'"
                    + " || (SELECT coalesce(string_agg(l::text, ';' ORDER BY lane), '') FROM lane_prio l)");
    }

    String actCount() throws SQLException {
        return query("SELECT count(*) FROM admin_acts");
    }

    private static void execute(String url, String statement) throws SQLException {
        try (var connection = DriverManager.getConnection(url); var handle = connection.createStatement()) {
            handle.execute(statement);
        }
    }

    private static void copy(Path from, Path to) throws IOException {
        try (var tree = Files.walk(from)) {
            for (var source : tree.toList()) {
                var target = to.resolve(from.relativize(source).toString());

                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(source, target);
                }
            }
        }
    }
}
