package org.pragmatica.temper.v2.temperd;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.terra.http.TerraHttpServer;
import org.pragmatica.terra.launcher.TerraLaunchPlan;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.io.TimeSpan.timeSpan;

/// The S3 first-slice proof, against a real PostgreSQL (a Testcontainers `postgres:16-alpine`, started by this class: Terra's own
/// database tests need an existing PostgreSQL, the build host has Docker). The launch is the shipped one: `src/main/terra`
/// (blueprint, terra.toml keys, schema) copied to a directory and started through `TerraLaunchPlan`, so Terra applies the
/// migrations, the slice is built over a real `SqlConnector` and the hand-written routes sit behind the real key validator.
/// The routes' pattern for the later slices: copy this class, change the rows and the paths.
@Testcontainers
class TicketRouteTest {
    private static final String SUBMIT_KEY = "test-submit-key-0123456789abcdef0123";
    private static final String AGENT_KEY = "test-agent-key-0123456789abcdef01234";
    private static final List<String> TABLES = List.of("tickets", "records", "hosts", "accepts", "lane_prio", "blobs", "admin_acts");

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
        execute("CREATE SCHEMA " + schema);
        copy(Path.of("src/main/terra"), directory);
        Files.writeString(directory.resolve("terra.toml"), """
                [http]
                port = 0
                security_mode = "api-key"

                [api_keys.submitter]
                key = "%s"
                roles = ["submit"]
                authorization_role = "VIEWER"

                [api_keys.agent]
                key = "%s"
                roles = ["agent"]
                authorization_role = "VIEWER"
                """.formatted(SUBMIT_KEY, AGENT_KEY));
        Files.writeString(directory.resolve("resources.toml"), "[database]\njdbc_url = \"" + jdbcUrl + "\"\n");
        server = TerraLaunchPlan.load(directory).await(timeSpan(15).seconds()).unwrap()
                                .start().await(timeSpan(60).seconds()).unwrap();
    }

    @AfterEach
    void close() throws Exception {
        if (server != null) {
            server.close().await(timeSpan(10).seconds()).unwrap();
        }
        execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }

    @Test
    void start_emptyDatabase_createsTheSevenTablesThroughTerraMigrations() throws Exception {
        var present = queryString("SELECT string_agg(table_name, ',' ORDER BY table_name) FROM information_schema.tables"
                                  + " WHERE table_schema = '" + schema + "' AND table_name IN ('"
                                  + String.join("','", TABLES) + "')");

        assertThat(List.of(present.split(","))).containsExactlyInAnyOrderElementsOf(TABLES);
        assertThat(queryString("SELECT COUNT(*) FROM aether_schema_history WHERE status = 'SUCCESS'")).isEqualTo("1");
    }

    @Test
    void get_storedTicket_answers200WithTheRow() throws Exception {
        executeInSchema("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state)"
                + " VALUES ('t-1', '{}'::jsonb, 5, now(), now(), 1024, 'abc123', 3, 'WAITING')");

        var response = get("/api/v1/tickets/t-1", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"id\":\"t-1\"", "\"state\":\"WAITING\"", "\"lastSeq\":3", "\"priority\":5",
                                             "\"source\":\"abc123\"");
    }

    @Test
    void get_missingTicket_answers404() throws Exception {
        var response = get("/api/v1/tickets/absent", SUBMIT_KEY);

        assertThat(response.statusCode()).isEqualTo(404);
    }

    @Test
    void get_keyWithoutTheSubmitRole_isRefusedWith403() throws Exception {
        executeInSchema("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state)"
                + " VALUES ('t-2', '{}'::jsonb, 1, now(), now(), 1, 'abc', 0, 'WAITING')");

        var response = get("/api/v1/tickets/t-2", AGENT_KEY);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).as("no row data in a refusal").doesNotContain("\"state\"", "\"source\"");
    }

    @Test
    void get_unknownKey_isRefusedWith401() throws Exception {
        assertThat(get("/api/v1/tickets/t-1", "not-a-configured-key-0123456789abcdef").statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> get(String path, String key) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path))
                                     .header("X-API-Key", key)
                                     .GET()
                                     .build();

            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private void execute(String sql) throws SQLException {
        execute(baseUrl, sql);
    }

    private void executeInSchema(String sql) throws SQLException {
        execute(jdbcUrl, sql);
    }

    private static void execute(String url, String sql) throws SQLException {
        try (var connection = DriverManager.getConnection(url);
             var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private String queryString(String sql) throws SQLException {
        try (var connection = DriverManager.getConnection(jdbcUrl);
             var statement = connection.createStatement();
             var rows = statement.executeQuery(sql)) {
            rows.next();

            return rows.getString(1);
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
