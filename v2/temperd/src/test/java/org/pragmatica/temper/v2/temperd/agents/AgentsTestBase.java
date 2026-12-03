package org.pragmatica.temper.v2.temperd.agents;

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
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.terra.http.TerraHttpServer;
import org.pragmatica.terra.launcher.TerraLaunchPlan;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.pragmatica.lang.io.TimeSpan.timeSpan;

/// The launch of the Agents HTTP tests: a Testcontainers `postgres:16-alpine`, the shipped `src/main/terra` copied to a directory
/// with test keys (one `agent`-role key per host, named by the host: the key's name is the host's name), a schema per test, and
/// helpers for rows and polls. The pattern is [TicketRouteTest]'s.
@Testcontainers
abstract class AgentsTestBase {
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
        if (server != null) {
            server.close().await(timeSpan(10).seconds()).unwrap();
        }
        execute(baseUrl, "DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }

    static String keyOf(String host) {
        return HOST_A.equals(host)
               ? KEY_A
               : KEY_B;
    }

    /// A plain `build` spec, as the controller core's fixtures make one.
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
            + " VALUES ('" + id + "', '" + Wire.MAPPER.writeAsString(spec()).unwrap() + "'::jsonb, 5, now(), now() + interval '1 hour',"
            + " 1, 'source-sha256', " + lastSeq + ", '" + state + "', '" + detail + "'::jsonb)");
    }

    /// A `hosts` row; `epoch` 0 stores none (a `NEW` host).
    void insertHost(String name, String state, long epoch) throws Exception {
        sql("INSERT INTO hosts(name, state, h_nominal, epoch) VALUES ('" + name + "', '" + state + "', 1000, "
            + (epoch == 0 ? "NULL" : String.valueOf(epoch)) + ")");
    }

    /// `OFFERED(host, epoch, seq)` made `secondsAgo` ago, as `state_detail`.
    static String offered(String host, long epoch, long seq, long secondsAgo) {
        return "{\"host\":\"" + host + "\",\"epoch\":" + epoch + ",\"seq\":" + seq + ",\"at\":\""
               + Instant.now().minusSeconds(secondsAgo) + "\"}";
    }

    /// A poll of the host on `epoch` with `free` of `h` 100, reporting `accepted`.
    static PollBody poll(long epoch, List<Accepted> accepted) {
        return new PollBody(epoch, "v1", "terms", 100, 100, 0, 0, 0, Partitions.partitions(0, 0, 0), accepted,
                            List.of(), List.of(), List.of(), List.of(), List.of());
    }

    static Accepted accepted(String id, long seq) {
        return Accepted.accepted(TicketId.fromWire(id), seq);
    }

    HttpResponse<String> post(String host, PollBody body) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request(host, body), HttpResponse.BodyHandlers.ofString());
        }
    }

    /// Every `polls` entry is sent at once, each from its own host, and the answers are returned in the same order.
    List<HttpResponse<String>> postTogether(List<String> hosts, List<PollBody> polls) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var sent = new ArrayList<CompletableFuture<HttpResponse<String>>>();

            for (var index = 0; index < polls.size(); index++) {
                sent.add(client.sendAsync(request(hosts.get(index), polls.get(index)), HttpResponse.BodyHandlers.ofString()));
            }

            return sent.stream().map(CompletableFuture::join).toList();
        }
    }

    private HttpRequest request(String host, PollBody body) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/agent/v1/poll"))
                          .header("X-API-Key", keyOf(host))
                          .header("Content-Type", "application/json")
                          .POST(HttpRequest.BodyPublishers.ofString(Wire.MAPPER.writeAsString(body).unwrap()))
                          .build();
    }

    static AnswerBody answer(HttpResponse<String> response) {
        return Wire.MAPPER.readString(response.body(), AnswerBody.class).unwrap();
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
