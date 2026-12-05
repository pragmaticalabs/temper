package org.pragmatica.temper.v2.temperd.gate;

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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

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
abstract class GateTestBase {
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
                """.formatted(TUNNEL_KEY, ADMIN_KEY, SUBMIT_KEY, "host-a", AGENT_KEY));
        Files.writeString(directory.resolve("resources.toml"), "[database]\njdbc_url = \"" + jdbcUrl + "\"\n");
        server = TerraLaunchPlan.load(directory).await(timeSpan(15).seconds()).unwrap()
                                .start().await(timeSpan(60).seconds()).unwrap();
    }

    @AfterEach
    void close() throws Exception {
        if (server != null) {
            server.close().await(timeSpan(10).seconds()).unwrap();
        }
        execute(baseUrl, "DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }

    static final String SHA_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    static final String SHA_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    static String body(long pr, String sha, String verdict) {
        return "{\"pr\":" + pr + ",\"sha\":\"" + sha + "\",\"verdict\":\"" + verdict + "\",\"by\":\"rev-1\",\"report\":\"s55/r.md\"}";
    }

    /// `POST /api/v1/accepts` with `key` and the raw JSON `body`.
    HttpResponse<String> post(String key, String body) throws Exception {
        return send(request("/api/v1/accepts", key).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    CompletableFuture<HttpResponse<String>> postLater(String key, String body) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return post(key, body);
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        });
    }

    HttpResponse<String> accepts(String key, String query) throws Exception {
        return send(request("/api/v1/accepts" + query, key).GET());
    }

    /// The answer of a post: the body as served, or the JSON an error answer carries in its problem `detail` (or `message`) (the status is the caller's check).
    static JsonNode answer(HttpResponse<String> response) {
        var node = json(response.body());

        if (node.has("outcome")) {
            return node;
        }
        var message = node.path("detail").asString(node.path("message").asString(""));
        var start = message.indexOf('{');

        return start < 0 ? node : json(message.substring(start));
    }

    HttpResponse<String> get(String path, String key) throws Exception {
        return send(request(path, key).GET());
    }

    /// A second connection that has inserted a REJECT row at (pr, sha) and not committed it.
    Connection holdingInsert(long pr, String sha) throws SQLException {
        var connection = DriverManager.getConnection(jdbcUrl);

        connection.setAutoCommit(false);
        try (var handle = connection.createStatement()) {
            handle.execute("INSERT INTO accepts(pr, sha, verdict, reviewer, report, accepted_at) VALUES (" + pr + ", '" + sha
                           + "', 'reject', 'held', 'held.md', now())");
        }

        return connection;
    }

    /// Blocks until the database shows a backend whose INSERT INTO accepts waits on a lock (pg_stat_activity), the observation that a post
    /// is queued behind a held row; a deadline is a test failure, never a pass.
    void awaitInsertWaitingOnALock() throws Exception {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);

        while (!"1".equals(query("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE 'INSERT INTO accepts%'"))) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("no INSERT INTO accepts waits on a lock after 30 s: the post did not queue behind the held row");
            }
            TimeUnit.MILLISECONDS.sleep(20);
        }
    }

    /// The SQLSTATE the database refuses `statement` with, empty when it accepts it.
    String refusalOf(String statement) throws SQLException {
        try {
            sql(statement);
            return "";
        } catch (SQLException refused) {
            return refused.getSQLState() + " " + refused.getMessage();
        }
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

    static JsonNode json(String body) {
        return JsonMapper.builder().build().readTree(body);
    }

    HttpRequest.Builder request(String path, String key) {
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
