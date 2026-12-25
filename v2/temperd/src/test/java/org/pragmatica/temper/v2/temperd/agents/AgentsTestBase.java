package org.pragmatica.temper.v2.temperd.agents;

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
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.terra.http.TerraHttpServer;
import org.pragmatica.terra.launcher.TerraLaunchPlan;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.io.TimeSpan.timeSpan;

/// The launch of the Agents HTTP tests: a Testcontainers `postgres:16-alpine`, the shipped `src/main/terra` copied to a directory
/// with test keys (one `agent`-role key per host, named by the host: the key's name is the host's name), a schema per test, and
/// helpers for rows and polls. The pattern is [TicketRouteTest]'s.
@Testcontainers
abstract class AgentsTestBase {
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    static final String HOST_A = "host-a";
    static final String HOST_B = "host-b";
    static final String LOG = TestArchive.LOG;
    static final String REPORT = TestArchive.REPORT;
    static final String SUBMIT_KEY = "test-submit-key-0123456789abcdef0123";
    private static final String KEY_A = "test-agent-a-key-0123456789abcdef0123";
    private static final String KEY_B = "test-agent-b-key-0123456789abcdef0123";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withCommand("postgres", "-c", "shared_preload_libraries=pg_stat_statements", "-c", "pg_stat_statements.track=all");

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
                max_content_length = %s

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
                """.formatted(shippedBodyCap(), HOST_A, KEY_A, HOST_B, KEY_B, SUBMIT_KEY) + extraHostKeys() + moreKeys());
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

    /// The body cap of the SHIPPED `terra.toml` (the test file above replaces the keys, not the cap): a test that sends 64 MiB passes
    /// only when the shipped file lifts the default 10 MiB cap, and one that sends 64 MiB + 1 only while it stops there.
    private static String shippedBodyCap() throws IOException {
        var found = Pattern.compile("(?m)^max_content_length\\s*=\\s*(\\d+)").matcher(Files.readString(Path.of("src/main/terra/terra.toml")));

        assertThat(found.find()).as("src/main/terra/terra.toml sets max_content_length").isTrue();
        return found.group(1);
    }

    static String keyOf(String host) {
        return HOST_A.equals(host)
               ? KEY_A
               : HOST_B.equals(host)
                 ? KEY_B
                 : "test-agent-" + host + "-key-0123456789abcdef0123";
    }

    /// The `agent` keys of `host-c0`..`host-c(EXTRA_HOSTS-1)`, the polling contenders of a many-host test (the key's name is the host's name).
    static final int EXTRA_HOSTS = 12;

    static String extraHost(int index) {
        return "host-c" + index;
    }

    private static String extraHostKeys() {
        return IntStream.range(0, EXTRA_HOSTS)
                        .mapToObj(index -> "\n[api_keys." + extraHost(index) + "]\nkey = \"" + keyOf(extraHost(index))
                                           + "\"\nroles = [\"agent\"]\nauthorization_role = \"VIEWER\"\n")
                        .collect(Collectors.joining());
    }

    /// Further `[api_keys.*]` sections of a test's own (none here): a key named as a test needs it, its value [keyOf] the name.
    String moreKeys() {
        return "";
    }

    /// One `[api_keys.<name>]` section whose key is [keyOf] `name`, with `roles` as given (empty: no `roles` line, Terra's default).
    static String keySection(String name, String roles) {
        return "\n[api_keys." + name + "]\nkey = \"" + keyOf(name) + "\"\n"
               + (roles.isEmpty()
                  ? ""
                  : "roles = [\"" + roles + "\"]\n")
               + "authorization_role = \"VIEWER\"\n";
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

    /// A poll of the host on `epoch` with `free` of `h` 100, reporting `accepted`: `free` is what the host can still take.
    static PollBody pollFree(long epoch, long free, List<Accepted> accepted) {
        return new PollBody(epoch, "v1", "terms", Math.max(100, free), free, 0, 0, 0, Partitions.partitions(0, 0, 0), accepted,
                            List.of(), List.of(), List.of(), List.of(), List.of());
    }

    /// A poll of the host on `epoch` stating one sealed record (`sealed[{id,hash}]`) and nothing else.
    static PollBody sealedPoll(long epoch, String id, String hash) {
        return new PollBody(epoch, "v1", "terms", 100, 100, 0, 0, 0, Partitions.partitions(0, 0, 0), List.of(),
                            List.of(), List.of(), List.of(), List.of(PollBody.Sealed.sealed(TicketId.fromWire(id), hash)), List.of());
    }

    /// The SHA-256 (lower-case hex) of the UTF-8 bytes of `text`: the hash the agent states for the record it sealed.
    static String hashOf(String text) {
        return Sha256.hex(text.getBytes(StandardCharsets.UTF_8)).unwrap();
    }

    /// `GET path` with `key`.
    HttpResponse<String> get(String key, String path) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(authorized(key, path).GET().build(), HttpResponse.BodyHandlers.ofString());
        }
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

    /// The base URI of the launched controller, for a client that is not this class's (the agent's own transport).
    URI controller() {
        return URI.create("http://localhost:" + server.port());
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

    static byte[] tar(Map<String, byte[]> members) {
        return TestArchive.tar(members);
    }

    static byte[] archiveOf(String log) {
        return TestArchive.archiveOf(log);
    }

    static byte[] archive() {
        return TestArchive.archive();
    }

    static String sha256(byte[] bytes) {
        return TestArchive.sha256(bytes);
    }

    /// The record of `host` on `epoch` naming the default archive.
    static String recordJson(String id, String host, long epoch, String version) {
        return recordJson(id, host, epoch, version, archive());
    }

    /// A `TicketRecord` of `host` on `epoch` as the agent uploads it (JSON): a refused record rewritten to name the host and the epoch;
    /// `version` is the agent version, so two versions of one ticket are two hashes.
    static String recordJson(String id, String host, long epoch, String version, byte[] archive) {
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
        var json = Wire.MAPPER.writeAsString(TicketRecord.refused(TicketId.fromWire(id),
                                                                  refusal,
                                                                  version,
                                                                  UtcInstant.utcInstant("2026-12-02T10:00:00Z").unwrap()))
                             .unwrap();

        assertThat(json).contains("\"host\":\"\"", "\"epoch\":0");
        var named = json.replace("\"host\":\"\"", "\"host\":\"" + host + "\"").replace("\"epoch\":0", "\"epoch\":" + epoch);

        return named.substring(0, named.length() - 1) + ",\"archive\":{\"sha256\":\"" + sha256(archive) + "\",\"size\":" + archive.length + "}}";
    }

    /// The agent's statement `sealed[{id,hash}]` of `record`, as the poll leaves it (RP-B): an upload of `record` is then the sealed one.
    void stateSealed(String host, long epoch, String id, String record) throws Exception {
        sql("UPDATE tickets SET sealed_hash = '" + hashOf(record) + "' WHERE id = '" + id + "'");
    }

    /// `RUNNING(host, epoch)` as `state_detail`.
    static String running(String host, long epoch) {
        return "{\"host\":\"" + host + "\",\"epoch\":" + epoch + "}";
    }

    /// The upload body for `record` with the default archive (the one [#recordJson] names): the record's bytes opaque, as base64 (RP-B).
    static String envelope(String record) {
        return envelope(record, archive());
    }

    static String envelope(String record, byte[] archive) {
        return "{\"record_b64\":\"" + base64(record) + "\",\"archive_b64\":\"" + Base64.getEncoder().encodeToString(archive) + "\"}";
    }

    static String base64(String record) {
        return Base64.getEncoder().encodeToString(record.getBytes(StandardCharsets.UTF_8));
    }

    /// `PUT /agent/v1/records/{id}` with `key` (IB4: the record upload is a PUT), the record alone as the body's `record`.
    HttpResponse<String> uploadRecord(String key, String id, String record) throws Exception {
        return uploadBody(key, id, envelope(record));
    }

    /// `PUT /agent/v1/records/{id}` with `key` and the whole upload body as given.
    HttpResponse<String> uploadBody(String key, String id, String body) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(authorized(key, "/agent/v1/records/" + id)
                                       .PUT(HttpRequest.BodyPublishers.ofString(body)).build(),
                               HttpResponse.BodyHandlers.ofString());
        }
    }

    /// `POST /agent/v1/records/{id}` with `key`: the verb the upload does not have.
    HttpResponse<String> postRecord(String key, String id, String record) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(authorized(key, "/agent/v1/records/" + id)
                                       .POST(HttpRequest.BodyPublishers.ofString(envelope(record))).build(),
                               HttpResponse.BodyHandlers.ofString());
        }
    }

    /// A poll sent from another thread, answered whenever the transaction gets its locks.
    CompletableFuture<HttpResponse<String>> postLater(String host, PollBody body) {
        return CompletableFuture.supplyAsync(() -> postUnchecked(host, body));
    }

    /// An upload sent from another thread.
    CompletableFuture<HttpResponse<String>> uploadLater(String key, String id, String body) {
        return CompletableFuture.supplyAsync(() -> uploadUnchecked(key, id, body));
    }

    private HttpResponse<String> postUnchecked(String host, PollBody body) {
        try {
            return post(host, body);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private HttpResponse<String> uploadUnchecked(String key, String id, String body) {
        try {
            return uploadRecord(key, id, body);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    /// The JDBC URL the launched `temperd` and the test connections use: what `LockWaits` watches.
    String jdbcUrl() {
        return jdbcUrl;
    }

    /// A second connection holding every `hosts` row `FOR UPDATE` until it is released: a transaction that needs those rows waits.
    HeldLock holdHosts() throws SQLException {
        var connection = DriverManager.getConnection(jdbcUrl);

        connection.setAutoCommit(false);
        try (var handle = connection.createStatement()) {
            handle.execute("SELECT name FROM hosts FOR UPDATE");
        }
        return HeldLock.heldLock(connection);
    }

    /// A second connection holding the rows `selection` selects (a `SELECT ... FOR UPDATE`) until it is released.
    HeldLock holdRows(String selection) throws SQLException {
        var connection = DriverManager.getConnection(jdbcUrl);

        connection.setAutoCommit(false);
        try (var handle = connection.createStatement()) {
            handle.execute(selection);
        }
        return HeldLock.heldLock(connection);
    }

    /// The held locks of [#holdHosts]; `release` commits and closes.
    record HeldLock(Connection connection) implements AutoCloseable {
        static HeldLock heldLock(Connection connection) {
            return new HeldLock(connection);
        }

        void release() throws SQLException {
            connection.commit();
            connection.close();
        }

        @Override
        public void close() throws SQLException {
            if (!connection.isClosed()) {
                release();
            }
        }
    }

    /// `POST /api/v1/sources` with `key`.
    HttpResponse<String> ingest(String key, byte[] content) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(authorized(key, "/api/v1/sources").POST(HttpRequest.BodyPublishers.ofByteArray(content)).build(),
                               HttpResponse.BodyHandlers.ofString());
        }
    }

    /// `GET /agent/v1/sources/{sha}` with `key`.
    HttpResponse<byte[]> fetchSource(String key, String sha) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(authorized(key, "/agent/v1/sources/" + sha).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        }
    }

    private HttpRequest.Builder authorized(String key, String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path)).header("X-API-Key", key);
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
