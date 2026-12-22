package org.pragmatica.temper.v2.e2e;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.pragmatica.lang.Option;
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
import org.pragmatica.temper.v2.temperd.rows.StateCodec;
import org.pragmatica.terra.http.TerraHttpServer;
import org.pragmatica.terra.launcher.TerraLaunchPlan;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.pragmatica.lang.io.TimeSpan.timeSpan;

/// One launched `temperd` over a real PostgreSQL, the way temperd's own tests launch it (the shipped `src/main/terra` through
/// `TerraLaunchPlan`, a schema of its own), with one key holding the `submit` role, which serves every read the CLI makes. The
/// rows are written through the codecs the slice reads with ([StateCodec], [ProtocolJson]).
final class LiveTemperd implements AutoCloseable {
    static final String KEY = "e2e-submit-key-0123456789abcdef01234";
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final PostgreSQLContainer<?> POSTGRES = started();

    private final String base;
    private final String schema;
    private final String jdbcUrl;
    private final TerraHttpServer server;

    private LiveTemperd(String base, String schema, String jdbcUrl, TerraHttpServer server) {
        this.base = base;
        this.schema = schema;
        this.jdbcUrl = jdbcUrl;
        this.server = server;
    }

    static LiveTemperd launch(Path directory) throws Exception {
        var base = POSTGRES.getJdbcUrl() + "&user=" + POSTGRES.getUsername() + "&password=" + POSTGRES.getPassword();
        var schema = "temperd_e2e_" + UUID.randomUUID().toString().replace("-", "");
        var url = base + "&currentSchema=" + schema;

        execute(base, "CREATE SCHEMA " + schema);

        return launched(directory, base, schema, url);
    }

    private static LiveTemperd launched(Path directory, String base, String schema, String url) throws Exception {
        copy(Path.of("../temperd/src/main/terra"), directory);
        Files.writeString(directory.resolve("terra.toml"), """
                [http]
                port = 0
                security_mode = "api-key"

                [api_keys.submitter]
                key = "%s"
                roles = ["submit"]
                authorization_role = "VIEWER"
                """.formatted(KEY));
        Files.writeString(directory.resolve("resources.toml"), "[database]\njdbc_url = \"" + url + "\"\n");

        var server = TerraLaunchPlan.load(directory).await(timeSpan(15).seconds()).unwrap()
                                    .start().await(timeSpan(60).seconds()).unwrap();

        return new LiveTemperd(base, schema, url, server);
    }

    /// A `temperd` over the `public` schema of a database of the caller's own, as the live one is: it applies the migrations, the caller
    /// writes rows through this object and then [#stop]s it. Never [#close] it: that drops the schema.
    static LiveTemperd launchPublic(Path directory, String jdbc) throws Exception {
        return launched(directory, jdbc, "public", jdbc);
    }

    void stop() {
        server.close().await(timeSpan(10).seconds()).unwrap();
    }

    String url() {
        return "http://localhost:" + server.port();
    }

    /// The CLI's variables for this temperd (C-V2-KEY, #300): `HOME` = `home`, holding `.config/temper/controller` (0600) with
    /// this url and `KEY`. The CLI refuses `TEMPER_URL` / `TEMPER_KEY`, so no test hands it either.
    Map<String, String> cliEnvironment(Path home) throws IOException {
        var file = home.resolve(".config/temper/controller");

        Files.createDirectories(file.getParent());
        Files.writeString(file, "url=" + url() + "\nkey=" + KEY + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));

        return Map.of("HOME", home.toString());
    }

    @Override
    public void close() throws Exception {
        server.close().await(timeSpan(10).seconds()).unwrap();
        execute(base, "DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }

    /// A ticket of one plain build, ingested with the record of a run that exited 0: the controller serves it with a verdict. Written the
    /// way ingest stores it (`RecordTransaction`): the record's exact bytes in `records.raw`, their SHA-256 as `records.hash`, as the
    /// `INGESTED` state's hash and as `tickets.sealed_hash`. No `archives` row: the reads of the CLI's wait do not touch it.
    void insertPassedTicket(String id, String lane) throws Exception {
        insertTicket(id, lane, Summary.empty());
    }

    /// The same ticket, its record carrying the given summary (C-PARITY: the per-module counts and the failure details a lane reads through `temper show`).
    void insertTicket(String id, String lane, Summary summary) throws Exception {
        insertTicket(id, lane, record(id, summary));
    }

    /// The same ticket, ingested with a record built elsewhere (the one the agent's seal path produced from a real run's reports).
    void insertTicket(String id, String lane, TicketRecord record) throws Exception {
        var submittedAt = Instant.now().minusSeconds(3600);
        var raw = ProtocolJson.mapper().writeAsString(record).unwrap().getBytes(StandardCharsets.UTF_8);
        var hash = sha256(raw);
        var state = StateCodec.encode(TicketState.Ingested.ingested(hash, UtcInstant.fromWire(submittedAt.toString()))).unwrap();

        insert("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail, lane, sealed_hash)"
               + " VALUES (?, ?::jsonb, 5, ?, ?, 1024, 'abc123', 1, ?, ?::jsonb, ?, ?)",
               id,
               ProtocolJson.mapper().writeAsString(spec()).unwrap(),
               Timestamp.from(submittedAt),
               Timestamp.from(submittedAt.plusSeconds(86400)),
               state.state(),
               state.detail(),
               lane,
               hash);
        insert("INSERT INTO records(id, hash, raw) VALUES (?, ?, ?)", id, hash, raw);
    }

    /// An `ACTIVE` host on epoch 1 with `hNominalGiB` of `H_nominal`, last polled now: the fleet the submit's admission measures a budget against.
    void insertHost(String name, long hNominalGiB) throws Exception {
        var bytes = hNominalGiB<< 30;

        insert("INSERT INTO hosts(name, state, h_nominal, epoch, last_poll, report) VALUES (?, 'ACTIVE', ?, 1, now(), ?::jsonb)",
               name,
               bytes,
               "{\"h\":" + bytes + ",\"free\":" + bytes + ",\"local_alarms\":[],\"revoked_held\":[]}");
    }

    /// What the controller stored for a ticket: its id, the spec it parsed, the budget it fixed and the sha256 of the source blob.
    record Stored(String id, Spec spec, long budget, String source) {}

    /// The one ticket of this schema, as the agent's offer would carry it.
    Stored onlyTicket() throws Exception {
        try (var connection = DriverManager.getConnection(jdbcUrl);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT id, spec::text, budget, source FROM tickets")) {
            if (!rows.next()) {
                throw new IllegalStateException("the controller stored no ticket");
            }

            var stored = new Stored(rows.getString(1), ProtocolJson.mapper().readString(rows.getString(2), Spec.class).unwrap(), rows.getLong(3), rows.getString(4));

            if (rows.next()) {
                throw new IllegalStateException("the controller stored more than one ticket");
            }

            return stored;
        }
    }

    private static String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    private static Spec spec() {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", List.of("verify"), List.of("FooTest#bar"), List.of(),
                                          Option.some(8), 1, false, List.of(), true, "isolated", Option.some(900)),
                          64L << 30)
                   .unwrap();
    }

    private static TicketRecord record(String id, Summary summary) {
        var at = UtcInstant.fromWire("2026-12-03T10:00:00Z");

        return TicketRecord.ticketRecord(TicketId.fromWire(id), Option.none(), "h1", 1, "v1", at, Option.some(at), Option.some(at),
                                         Option.some(at), Option.<Long> none(), Exit.Exited.exited(0), Option.some(0), false,
                                         WindowKills.NONE, WindowDeltas.quiet(), Counts.none(), ManifestResult.unspecified(),
                                         summary, Option.none(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none())
                           .unwrap();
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
