package org.pragmatica.temper.v2.temperd.tickets;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.terra.http.TerraHttpServer;
import org.pragmatica.terra.launcher.TerraLaunchPlan;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;
import org.pragmatica.temper.v2.temperd.rows.TestHostKey;

import static org.pragmatica.lang.io.TimeSpan.timeSpan;

/// One launched `temperd` over a real PostgreSQL for a test: the shipped `src/main/terra` (blueprint, schema) started through
/// `TerraLaunchPlan` in a schema of its own, a `submit` key and the builder key of `agent-host`, plus the helpers every test of the slice uses: HTTP
/// calls with a key, and rows written by JDBC through the same codecs the slice reads with ([StateCodec], [ProtocolJson]).
/// The container is one per JVM (a Testcontainers `postgres:16-alpine`, started by the first test that launches).
final class TemperdHarness implements AutoCloseable {
    static final String SUBMIT_KEY = "test-submit-key-0123456789abcdef0123";
    static final String AGENT_KEY = TestHostKey.key("agent-host");
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final PostgreSQLContainer<?> POSTGRES = started();

    private final String baseUrl;
    private final String schema;
    private final String jdbcUrl;
    private final TerraHttpServer server;

    private TemperdHarness(String baseUrl, String schema, String jdbcUrl, TerraHttpServer server) {
        this.baseUrl = baseUrl;
        this.schema = schema;
        this.jdbcUrl = jdbcUrl;
        this.server = server;
    }

    static TemperdHarness launch(Path directory) throws Exception {
        return launch(directory, "");
    }

    /// The same with more lines in the `[http]` table.
    static TemperdHarness launch(Path directory, String http) throws Exception {
        var base = POSTGRES.getJdbcUrl() + "&user=" + POSTGRES.getUsername() + "&password=" + POSTGRES.getPassword();
        var schema = "temperd_test_" + UUID.randomUUID().toString().replace("-", "");
        var url = base + "&currentSchema=" + schema;

        execute(base, "CREATE SCHEMA " + schema);
        copy(Path.of("src/main/terra"), directory);
        Files.writeString(directory.resolve("terra.toml"), """
                [http]
                port = 0
                security_mode = "api-key"
                %s

                [api_keys.submitter]
                key = "%s"
                roles = ["submit"]
                authorization_role = "VIEWER"
                """.formatted(http, SUBMIT_KEY));
        Files.writeString(directory.resolve("resources.toml"), "[database]\njdbc_url = \"" + url + "\"\n");

        var server = TerraLaunchPlan.load(directory).await(timeSpan(15).seconds()).unwrap()
                                    .start().await(timeSpan(60).seconds()).unwrap();

        TestHostKey.insert(url, "agent-host");

        return new TemperdHarness(base, schema, url, server);
    }

    @Override
    public void close() throws Exception {
        server.close().await(timeSpan(10).seconds()).unwrap();
        execute(baseUrl, "DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }

    int port() {
        return server.port();
    }

    HttpResponse<String> get(String path, String key) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path)).header("X-API-Key", key).GET());
    }

    HttpResponse<String> post(String path, String key) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path))
                               .header("X-API-Key", key)
                               .POST(HttpRequest.BodyPublishers.noBody()));
    }

    HttpResponse<String> postJson(String path, String key, String body) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path))
                               .header("X-API-Key", key)
                               .header("Content-Type", "application/json")
                               .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    String queryString(String sql) throws SQLException {
        try (var connection = DriverManager.getConnection(jdbcUrl);
             var statement = connection.createStatement();
             var rows = statement.executeQuery(sql)) {
            rows.next();

            return rows.getString(1);
        }
    }

    void executeInSchema(String sql) throws SQLException {
        execute(jdbcUrl, sql);
    }

    String tablesPresent(List<String> tables) throws SQLException {
        return queryString("SELECT string_agg(table_name, ',' ORDER BY table_name) FROM information_schema.tables"
                           + " WHERE table_schema = '" + schema + "' AND table_name IN ('" + String.join("','", tables) + "')");
    }

    /// A ticket row of one plain build, written the way the slice reads it. `submittedAt` is the row's `submitted_at`, the
    /// deadline is a day after it (an hour-old ticket must not read as lapsed).
    void insertTicket(String id, String lane, Instant submittedAt, TicketState state) throws Exception {
        var columns = StateCodec.encode(state).unwrap();

        insert("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail, lane, sealed_hash)"
               + " VALUES (?, ?::jsonb, 5, ?, ?, 1024, 'abc123', 1, ?, ?::jsonb, ?, CASE WHEN ? = 'INGESTED' THEN 'placeholder' END)",
               id,
               ProtocolJson.mapper().writeAsString(spec()).unwrap(),
               Timestamp.from(submittedAt),
               Timestamp.from(submittedAt.plusSeconds(86400)),
               columns.state(),
               columns.detail(),
               lane,
               columns.state());
    }

    /// The record of `id` as ingest stores it: `raw` the mapper's bytes, `hash` their SHA-256 (the `hash` argument is the label the caller
    /// gave the ticket's `INGESTED` state, not the stored hash: Invariant R recomputes it), and `tickets.sealed_hash` the same hash.
    void insertRecord(String id, String hash, TicketRecord record) throws Exception {
        var text = ProtocolJson.mapper().writeAsString(record).unwrap();
        var sha = sha256(text);

        insert("INSERT INTO records(id, hash, raw) VALUES (?, ?, ?)",
               id,
               sha,
               text.getBytes(StandardCharsets.UTF_8));
        insert("UPDATE tickets SET sealed_hash = ? WHERE id = ?", sha, id);
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    void insertHost(String name, Instant lastPoll) throws Exception {
        insert("INSERT INTO hosts(name, state, h_nominal, epoch, last_poll, report) VALUES (?, 'ACTIVE', 100, 1, ?, ?::jsonb)",
               name,
               Timestamp.from(lastPoll),
               "{\"h\":100,\"free\":100,\"local_alarms\":[],\"revoked_held\":[]}");
    }

    static Spec spec() {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", List.of("verify"), List.of("FooTest#bar"), List.of(),
                                          Option.some(8), 1, false, List.of(), true, "isolated", Option.some(900)),
                          64L << 30)
                   .unwrap();
    }

    /// A record of a build that ran on host `h1` and ended with `exit` (`rc` agrees with it), and `diskFreeEnd` bytes free.
    static TicketRecord record(String id, Exit exit, Option<Integer> rc, Option<Long> diskFreeEnd) {
        return record(id, exit, rc, diskFreeEnd, Option.none(), Option.none());
    }

    /// The same record, with the job cgroup's end readings (#470): `memory.peak` and the `anon` of `memory.stat`, in bytes.
    static TicketRecord record(String id, Exit exit, Option<Integer> rc, Option<Long> diskFreeEnd, Option<Long> memPeakBytes, Option<Long> memAnonEndBytes) {
        var at = UtcInstant.fromWire("2026-12-03T10:00:00Z");

        return TicketRecord.ticketRecord(TicketId.fromWire(id), Option.none(), "h1", 1, "v1", at, Option.some(at), Option.some(at),
                                         Option.some(at), diskFreeEnd, exit, rc, false, WindowKills.NONE, WindowDeltas.quiet(),
                                         Counts.none(), ManifestResult.unspecified(), Summary.empty(), Option.none(), Option.none(), Option.none(), Option.none(),
                                         memPeakBytes, memAnonEndBytes, Option.none(), Option.none(), Option.none())
                           .unwrap();
    }

    /// The wire form of an absent `Option`: the mapper writes `null` for it, a reader treats null and missing alike.
    static boolean absent(JsonNode node, String name) {
        return node.path(name).isNull() || node.path(name).isMissingNode();
    }

    static JsonNode json(String body) {
        return JsonMapper.builder().build().readTree(body);
    }

    static HostName host(String name) {
        return HostName.hostName(name).unwrap();
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private void insert(String sql, Object... parameters) throws SQLException {
        try (var connection = DriverManager.getConnection(jdbcUrl);
             var statement = connection.prepareStatement(sql)) {
            for (var index = 0; index < parameters.length; index++) {
                statement.setObject(index + 1, parameters[index]);
            }
            statement.executeUpdate();
        }
    }

    private static PostgreSQLContainer<?> started() {
        var container = new PostgreSQLContainer<>("postgres:16-alpine");

        container.start();

        return container;
    }

    private static void execute(String url, String sql) throws SQLException {
        try (var connection = DriverManager.getConnection(url);
             var statement = connection.createStatement()) {
            statement.execute(sql);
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
