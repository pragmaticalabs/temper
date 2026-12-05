package org.pragmatica.temper.v2.temperd.tunnel;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.terra.http.TerraHttpServer;
import org.pragmatica.terra.launcher.TerraLaunchPlan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.pragmatica.lang.io.TimeSpan.timeSpan;


/// The launch of the Tunnel HTTP tests: a Testcontainers `postgres:16-alpine`, the shipped `src/main/terra` with test keys (one
/// `tunnel` key, one `admin`, one `submit`, one `agent` key per host named by the host), a schema per test, and the controller's start
/// placed through `temperd.started-at`. The pattern is the Fleet tests' base, which is package-private to its slice.
@Testcontainers
abstract class TunnelTestBase {
    static final String HOST_A = "host-a";
    static final String HOST_B = "host-b";
    static final String TUNNEL_KEY = "test-tunnel-key-0123456789abcdef0123";
    static final String ADMIN_KEY = "test-admin-key-0123456789abcdef01234";
    static final String SUBMIT_KEY = "test-submit-key-0123456789abcdef0123";
    static final String AGENT_KEY = "test-agent-a-key-0123456789abcdef0123";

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
        Files.writeString(directory.resolve("terra.toml"), """
                [http]
                port = 0
                security_mode = "api-key"

                [api_keys.tunnel]
                key = "%s"
                roles = ["tunnel"]
                authorization_role = "VIEWER"

                [api_keys.ops-admin]
                key = "%s"
                roles = ["admin"]
                authorization_role = "ADMIN"

                [api_keys.submitter]
                key = "%s"
                roles = ["submit"]
                authorization_role = "VIEWER"

                [api_keys.%s]
                key = "%s"
                roles = ["agent"]
                authorization_role = "VIEWER"
                """.formatted(TUNNEL_KEY, ADMIN_KEY, SUBMIT_KEY, HOST_A, AGENT_KEY));
        Files.writeString(directory.resolve("resources.toml"), "[database]\njdbc_url = \"" + jdbcUrl + "\"\n");
        server = TerraLaunchPlan.load(directory).await(timeSpan(15).seconds()).unwrap()
                                .start().await(timeSpan(60).seconds()).unwrap();
    }

    @AfterEach
    void close() throws Exception {
        System.clearProperty(ControllerClock.STARTED_AT_PROPERTY);
        if (server != null) {
            server.close().await(timeSpan(10).seconds()).unwrap();
        }
        execute(baseUrl, "DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }

    /// The controller started `secondsAgo` ago, from now on.
    static void controllerStartedAgo(long secondsAgo) {
        System.setProperty(ControllerClock.STARTED_AT_PROPERTY, Instant.now().minusSeconds(secondsAgo).toString());
    }

    /// `POST /api/v1/hosts/{host}/tunnel` with `key`, the event as the plain-text body (MARKED GUESS: the wire form).
    HttpResponse<String> tunnel(String host, String key, String event) throws Exception {
        return send(request("/api/v1/hosts/" + host + "/tunnel", key).header("Content-Type", "text/plain")
                                                                    .POST(HttpRequest.BodyPublishers.ofString(event)));
    }

    /// A tunnel post from another thread, answered whenever the transaction gets its host row.
    CompletableFuture<HttpResponse<String>> tunnelLater(String host, String event) {
        return CompletableFuture.supplyAsync(() -> unchecked(host, event));
    }

    private HttpResponse<String> unchecked(String host, String event) {
        try {
            return tunnel(host, TUNNEL_KEY, event);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    HttpResponse<String> get(String path, String key) throws Exception {
        return send(request(path, key).GET());
    }

    JsonNode hosts() throws Exception {
        return json(get("/api/v1/hosts", SUBMIT_KEY).body());
    }

    /// The `GET /api/v1/hosts` entry of `name`.
    JsonNode host(String name) throws Exception {
        for (var entry : hosts()) {
            if (name.equals(entry.path("name").asString())) {
                return entry;
            }
        }
        throw new AssertionError("no host " + name + " in the served list");
    }

    List<String> alarmIds() throws Exception {
        var ids = new ArrayList<String>();

        for (var entry : json(get("/api/v1/alarms", SUBMIT_KEY).body())) {
            ids.add(entry.path("id").asString());
        }

        return ids;
    }

    /// `POST /agent/v1/poll` of epoch 1 from `host-a`'s key.
    HttpResponse<String> poll() throws Exception {
        var body = new PollBody(1, "v1", "terms", 1000, 1000, 0, 0, 0, Partitions.partitions(0, 0, 0),
                                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

        return send(request("/agent/v1/poll", AGENT_KEY).header("Content-Type", "application/json")
                                                       .POST(HttpRequest.BodyPublishers.ofString(ProtocolJson.mapper().writeAsString(body).unwrap())));
    }

    /// An ACTIVE host on epoch 1 with `H_nominal` 1000 that polled `secondsSincePoll` ago and has no tunnel event.
    void insertHost(String name, long secondsSincePoll) throws Exception {
        sql("INSERT INTO hosts(name, state, h_nominal, epoch, last_poll, report) VALUES ('" + name + "', 'ACTIVE', 1000, 1,"
            + " now() - interval '" + secondsSincePoll + " seconds', '{\"h\":1000,\"free\":1000,\"local_alarms\":[],\"revoked_held\":[]}'::jsonb)");
    }

    /// The JDBC URL the launched `temperd` and the test connections use: what `LockWaits` watches.
    String jdbcUrl() {
        return jdbcUrl;
    }

    /// A second connection holding every `hosts` row `FOR UPDATE` until it commits: a transaction that needs one waits.
    Connection holdHosts() throws SQLException {
        var connection = DriverManager.getConnection(jdbcUrl);

        connection.setAutoCommit(false);
        try (var handle = connection.createStatement()) {
            handle.execute("SELECT name FROM hosts FOR UPDATE");
        }

        return connection;
    }

    /// Every `hosts` row as one text: a call that must change nothing leaves this text as it was.
    String hostRows() throws SQLException {
        return query("SELECT coalesce(string_agg(h::text, ';' ORDER BY name), '') FROM hosts h");
    }

    void sql(String statement) throws SQLException {
        execute(jdbcUrl, statement);
    }

    String query(String statement) throws SQLException {
        try (var connection = DriverManager.getConnection(jdbcUrl);
             var handle = connection.createStatement();
             var rows = handle.executeQuery(statement)) {
            return rows.next()
                   ? rows.getString(1)
                   : "";
        }
    }

    /// The wire form of an absent `Option`: the mapper writes `null` for it, a reader treats null and missing alike.
    static boolean absent(JsonNode node, String name) {
        return node.path(name).isNull() || node.path(name).isMissingNode();
    }

    static JsonNode json(String body) {
        return JsonMapper.builder().build().readTree(body);
    }

    private HttpRequest.Builder request(String path, String key) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path)).header("X-API-Key", key);
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static void execute(String url, String statement) throws SQLException {
        try (var connection = DriverManager.getConnection(url);
             var handle = connection.createStatement()) {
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
