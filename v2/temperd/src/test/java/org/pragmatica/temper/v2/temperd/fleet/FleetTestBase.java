package org.pragmatica.temper.v2.temperd.fleet;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.controller.TunnelEvent;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;
import org.pragmatica.terra.http.TerraHttpServer;
import org.pragmatica.terra.launcher.TerraLaunchPlan;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.pragmatica.lang.io.TimeSpan.timeSpan;

/// The launch of the Fleet HTTP tests: a Testcontainers `postgres:16-alpine`, the shipped `src/main/terra` with test keys (`submit` and
/// one `agent` key per host named by the host), a schema per test, helpers for host and
/// ticket rows, and the controller's start placed through `temperd.started-at` (so a test sets "the controller started 10 minutes
/// ago" or "10 seconds ago" without waiting `T`). The pattern is the Agents tests' base.
@Testcontainers
abstract class FleetTestBase {
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    static final String HOST_A = "host-a";
    static final String HOST_B = "host-b";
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
        Files.writeString(directory.resolve("terra.toml"), """
                [http]
                port = 0
                security_mode = "api-key"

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
                """.formatted(HOST_A, KEY_A, HOST_B, KEY_B, SUBMIT_KEY));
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

    static String keyOf(String host) {
        return HOST_A.equals(host)
               ? KEY_A
               : KEY_B;
    }

    HttpResponse<String> get(String path, String key) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path))
                                          .header("X-API-Key", key)
                                          .GET()
                                          .build(),
                               HttpResponse.BodyHandlers.ofString());
        }
    }

    JsonNode hosts() throws Exception {
        return json(get("/api/v1/hosts", SUBMIT_KEY).body());
    }

    /// The `hosts` entry of `name`.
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

    HttpResponse<String> poll(String host, PollBody body) throws Exception {
        return pollRaw(host, ProtocolJson.mapper().writeAsString(body).unwrap());
    }

    /// A poll with `body` as the request text, whatever it is.
    HttpResponse<String> pollRaw(String host, String body) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/agent/v1/poll"))
                                          .header("X-API-Key", keyOf(host))
                                          .header("Content-Type", "application/json")
                                          .POST(HttpRequest.BodyPublishers.ofString(body))
                                          .build(),
                               HttpResponse.BodyHandlers.ofString());
        }
    }

    /// A poll of epoch 1 of a host whose `H` is 1000, with `free` of it and `alarms` as its `local_alarms[]`.
    static PollBody pollWith(long free, List<String> alarms) {
        return new PollBody(1, "v1", "terms", 1000, free, 0, 0, 0, Partitions.partitions(0, 0, 0),
                            List.of(), List.of(), List.of(), List.of(), List.of(), alarms);
    }

    /// An ACTIVE host on epoch 1 with `H_nominal` 1000 that polled `secondsSincePoll` ago, reporting `free` of 1000, `alarms` as
    /// its local alarms and `revokedHeld` ids; a `tunnel` event (JSON of the core's [TunnelEvent]) when not null.
    void insertHost(String name, String state, long secondsSincePoll, long free, List<String> alarms, List<String> revokedHeld, String tunnel)
    throws Exception {
        sql("INSERT INTO hosts(name, state, h_nominal, epoch, last_poll, report, tunnel) VALUES ('" + name + "', '" + state + "', 1000, 1,"
            + " now() - interval '" + secondsSincePoll + " seconds', '{\"h\":1000,\"free\":" + free + ",\"local_alarms\":" + array(alarms)
            + ",\"revoked_held\":" + array(revokedHeld) + "}'::jsonb, " + (tunnel == null
                                                                           ? "NULL"
                                                                           : "'" + tunnel + "'::jsonb") + ")");
    }

    void insertHost(String name, long secondsSincePoll, long free) throws Exception {
        insertHost(name, "ACTIVE", secondsSincePoll, free, List.of(), List.of(), null);
    }

    static String tunnelDown(long secondsAgo) {
        return ProtocolJson.mapper()
                           .writeAsString(TunnelEvent.down("failed", UtcInstant.utcInstant(Instant.now().minusSeconds(secondsAgo)).unwrap()))
                           .unwrap();
    }

    /// A `tickets` row of one plain build with `budget`, in `state`, submitted `secondsAgo` ago (so a larger value sorts first at
    /// one priority), the queue deadline an hour away.
    void insertTicket(String id, long budget, long secondsAgo, TicketState state) throws Exception {
        var columns = StateCodec.encode(state).unwrap();

        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail)"
            + " VALUES ('" + id + "', '" + ProtocolJson.mapper().writeAsString(spec()).unwrap() + "'::jsonb, 5,"
            + " now() - interval '" + secondsAgo + " seconds', now() + interval '1 hour', " + budget + ", 'source-sha256', 1, '"
            + columns.state() + "', '" + columns.detail() + "'::jsonb)");
    }

    static Spec spec() {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", List.of("verify"), List.of(), List.of(), Option.none(), 1,
                                          false, List.of(), false, "host", Option.none()),
                          64L << 30)
                   .unwrap();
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

    private static String array(List<String> texts) {
        return "[" + String.join(",", texts.stream().map(text -> "\"" + text + "\"").toList()) + "]";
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
