package org.pragmatica.temper.v2.e2e;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

/// `ops/v2/release/check-rows` (#556 rule 3) against a real database and the built Terra archive. The source is a `postgres:16` of its own
/// per test (the Debian image: the copy and the controller run the source's image), seeded through the shipped migrations. `docker` on the
/// script's PATH is a shim that records argv and each `--env-file` and then runs the real one, so every run also proves (g): no container it
/// made is left and the source holds the rows it held, and (h): no key or password in argv or output.
class CheckRowsEndToEndTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final String AGENTS_SHA = "89abcdef0123456789abcdef0123456789abcdef";
    private static final String HEADER = "release " + SHA + ", agents' release " + AGENTS_SHA + "\n";
    private static final String PLAIN = "aaaaaaaaaaa1";
    private static final String ORIGINAL = "aaaaaaaaaaa2";
    private static final String REBOOK = "aaaaaaaaaaa3";
    private static final String REFUSED = "rrrrrrrrrrr1";

    private final PostgreSQLContainer<?> source = new PostgreSQLContainer<>("postgres:16");

    @TempDir
    Path dir;

    private String jdbc;

    private record Ran(int rc, String out) {}

    @BeforeEach
    void seed() throws Exception {
        source.start();
        jdbc = source.getJdbcUrl() + "&user=" + source.getUsername() + "&password=" + source.getPassword();

        var temperd = LiveTemperd.launchPublic(Files.createDirectories(dir.resolve("terra")), jdbc);

        temperd.insertHost("h1", 64);
        for (var id : List.of(PLAIN, ORIGINAL, REBOOK)) {
            temperd.insertPassedTicket(id, "lane-check");
        }
        temperd.close();
        sql("UPDATE tickets SET rebooked_as = '" + REBOOK + "' WHERE id = '" + ORIGINAL + "'");
        sql("UPDATE tickets SET rebook_of = '" + ORIGINAL + "' WHERE id = '" + REBOOK + "'");
        var tar = tar("the log of the run\n");
        archive(PLAIN, tar);
        sql("INSERT INTO archives(id, tar) VALUES ('" + PLAIN + "', decode('" + HexFormat.of().formatHex(tar) + "', 'hex'))");
        archive(REBOOK, tar);
        sql("INSERT INTO archives(id, tar, expired_at) VALUES ('" + REBOOK + "', NULL, now())");
        sql("INSERT INTO refusals(id, lane, spec, source, reason, refused_at) VALUES ('" + REFUSED
            + "', 'lane-check', '{}'::jsonb, 'source-sha256', 'budget-over-score-bound', now())");
        sql("INSERT INTO accepts(pr, sha, verdict, reviewer, report, accepted_at) VALUES (7, '" + SHA + "', 'accept', 'rev', 'r.md', now())");
    }

    @AfterEach
    void stop() {
        source.stop();
    }

    @Test
    void goodRowsOfEveryKind_areAllRead_fromTheContainer_fromADump_andFromABackup() throws Exception {
        var expected = """
                %srows open-for-agents read 0 of 0
                rows hosts read 1 of 1
                rows tickets read 3 of 3
                rows refusals read 1 of 1
                rows records read 3 of 3
                rows logs read 1 of 1
                rows logs-expired read 1 of 1
                rows accepts read 1 of 1
                CHECK-ROWS OK %s
                """.formatted(HEADER, SHA);
        // Terra's ledger holds rows in these two as well: no decoder, and no reason not to run
        assertThat(one("SELECT count(*) FROM aether_schema_history_meta")).isNotEqualTo("0");
        assertThat(one("SELECT count(*) FROM aether_schema_owner")).isNotEqualTo("0");
        var fromContainer = check(release(builtArchive()), "--from", source.getContainerId());

        assertThat(fromContainer.out()).isEqualTo(expected);
        assertThat(fromContainer.rc()).isZero();

        assertThat(source.execInContainer("sh", "-c", "pg_dump -Fc -U " + source.getUsername() + " -d " + source.getDatabaseName() + " -f /tmp/live.dump")
                         .getExitCode()).isZero();
        var dump = dir.resolve("live.dump");
        source.copyFileFromContainer("/tmp/live.dump", dump.toString());
        var fromDump = check(release(builtArchive()), "--dump", dump.toString(), "--image", "postgres:16");

        assertThat(fromDump.out()).isEqualTo(expected);
        assertThat(fromDump.rc()).isZero();

        var backup = backup();
        var fromBackup = check(release(builtArchive()), "--from", source.getContainerId(), "--backup", backup.toString());

        assertThat(fromBackup.out()).isEqualTo(expected);
        assertThat(fromBackup.rc()).isZero();
    }

    /// The two damages PostgreSQL does not name itself: it reads a zeroed block as an empty one, and tar sees intact headers in both files.
    @Test
    void aBackupWithAZeroedBlock_isNotRun_neverOkWithFewerRows() throws Exception {
        var table = one("SELECT pg_relation_filepath('accepts')");
        var backup = backup();
        zeroFirstBlock(backup, table);

        var ran = stoppedAtTheCopy(backup);

        assertThat(ran.out()).startsWith(HEADER + "CHECK-ROWS NOT RUN the backup is not whole").contains("checksum mismatch for file \"" + table + "\"");
        assertThat(ran.rc()).isEqualTo(4);
    }

    @Test
    void aBackupWithoutItsLastWalSegment_isNotRun_beforeTheCopyStarts() throws Exception {
        var backup = backup();
        withoutLastWalSegment(backup);

        var ran = stoppedAtTheCopy(backup);

        assertThat(ran.out()).startsWith(HEADER + "CHECK-ROWS NOT RUN the backup is not whole");
        assertThat(ran.rc()).isEqualTo(4);
    }

    @Test
    void aTicketWhoseSpecDoesNotDecode_isRefusedByName() throws Exception {
        sql("UPDATE tickets SET spec = '{\"not\":\"a spec\"}'::jsonb WHERE id = '" + PLAIN + "'");

        var ran = check(release(builtArchive()), "--from", source.getContainerId());

        assertThat(ran.out()).contains("UNREADABLE tickets " + PLAIN + " ").contains("CHECK-ROWS REFUSED ").doesNotContain("CHECK-ROWS OK").doesNotContain("UNREADABLE agents");
        assertThat(ran.rc()).isEqualTo(3);
    }

    /// An open ticket travels to an agent, which still runs the release of `--agents`: one spec that release cannot decode loses the whole poll
    /// answer. A closed one never travels, so only the new release reads it.
    @Test
    void anOpenTicketTheAgentsReleaseCannotRead_isRefusedByName_andAClosedOneIsNotAskedFor() throws Exception {
        sql("UPDATE tickets SET spec = '{\"not\":\"a spec\"}'::jsonb WHERE id IN ('" + PLAIN + "', '" + REBOOK + "')");
        sql("UPDATE tickets SET state = 'WAITING', state_detail = '{}'::jsonb, sealed_hash = NULL WHERE id = '" + PLAIN + "'");
        sql("DELETE FROM archives WHERE id = '" + PLAIN + "'");
        sql("DELETE FROM records WHERE id = '" + PLAIN + "'");

        var ran = check(release(builtArchive()), "--from", source.getContainerId());

        assertThat(ran.out()).contains("rows open-for-agents read 0 of 1\n").contains("UNREADABLE agents " + PLAIN + " ")
                             .contains("UNREADABLE tickets " + REBOOK + " ").doesNotContain("UNREADABLE agents " + REBOOK);
        assertThat(ran.rc()).isEqualTo(3);
    }

    @Test
    void anOpenTicketTheAgentsReleaseReads_isCounted() throws Exception {
        sql("UPDATE tickets SET state = 'WAITING', state_detail = '{}'::jsonb, sealed_hash = NULL WHERE id = '" + PLAIN + "'");
        sql("DELETE FROM archives WHERE id = '" + PLAIN + "'");
        sql("DELETE FROM records WHERE id = '" + PLAIN + "'");

        var ran = check(release(builtArchive()), "--from", source.getContainerId());

        assertThat(ran.out()).startsWith(HEADER + "rows open-for-agents read 1 of 1\n").endsWith("CHECK-ROWS OK " + SHA + "\n");
        assertThat(ran.rc()).isZero();
    }

    @Test
    void aRecordWhoseStoredTextDoesNotDecode_isRefusedByName() throws Exception {
        // both hashes agree with the bytes, so only the decoding can fail
        var bytes = "not a record".getBytes(StandardCharsets.UTF_8);
        sql("UPDATE records SET raw = decode('" + HexFormat.of().formatHex(bytes) + "', 'hex'), hash = '" + sha256(bytes) + "' WHERE id = '" + PLAIN + "'");
        sql("UPDATE tickets SET sealed_hash = '" + sha256(bytes) + "' WHERE id = '" + PLAIN + "'");

        var ran = check(release(builtArchive()), "--from", source.getContainerId());

        assertThat(ran.out()).contains("UNREADABLE records " + PLAIN + " 500").contains("CHECK-ROWS REFUSED ");
        assertThat(ran.rc()).isEqualTo(3);
    }

    @Test
    void aBrokenArchiveLog_isRefusedByName() throws Exception {
        sql("UPDATE archives SET tar = tar || '\\x00'::bytea WHERE id = '" + PLAIN + "'");

        var ran = check(release(builtArchive()), "--from", source.getContainerId());

        assertThat(ran.out()).contains("rows logs read 0 of 1\n").contains("UNREADABLE logs " + PLAIN + " 500\nCHECK-ROWS REFUSED 1\n");
        assertThat(ran.rc()).isEqualTo(3);
    }

    @Test
    void anUnknownTableWithRows_isNotRun_byName_andAnEmptyOneIsNot() throws Exception {
        sql("CREATE TABLE empty_extra (x int)");
        sql("CREATE TABLE surprise (x int)");
        sql("INSERT INTO surprise VALUES (1)");

        var ran = check(release(builtArchive()), "--from", source.getContainerId());

        assertThat(ran.out()).startsWith(HEADER + "CHECK-ROWS NOT RUN ").contains("public.surprise").doesNotContain("empty_extra");
        assertThat(ran.rc()).isEqualTo(4);
    }

    @Test
    void aControllerThatDoesNotStart_isNotRun_neverOk() throws Exception {
        var zip = dir.resolve("broken.zip");
        try (var out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("bin/terra"));
            out.write("echo no start >&2\nexit 1\n".getBytes(StandardCharsets.UTF_8));
        }

        var ran = check(release(zip), "--from", source.getContainerId());

        assertThat(ran.out()).startsWith(HEADER + "CHECK-ROWS NOT RUN the controller of " + SHA + " did not start").doesNotContain("CHECK-ROWS OK");
        assertThat(ran.rc()).isEqualTo(4);
    }

    @Test
    void anUnreadableOriginalWithAGoodRebook_isRefusedByName() throws Exception {
        sql("UPDATE tickets SET spec = '{\"not\":\"a spec\"}'::jsonb WHERE id = '" + ORIGINAL + "'");

        var ran = check(release(builtArchive()), "--from", source.getContainerId());

        assertThat(ran.out()).contains("rows tickets read 2 of 3\n").contains("UNREADABLE tickets " + ORIGINAL + " UNREADABLE\n").contains("CHECK-ROWS REFUSED ");
        assertThat(ran.rc()).isEqualTo(3);
    }

    @Test
    void anUnreadableRefusal_isRefusedByName_asARefusal() throws Exception {
        sql("UPDATE refusals SET reason = 'no-such-reason'");

        var ran = check(release(builtArchive()), "--from", source.getContainerId());

        assertThat(ran.out()).contains("rows refusals read 0 of 1\n").contains("UNREADABLE refusals " + REFUSED + " UNREADABLE\n").contains("CHECK-ROWS REFUSED ");
        assertThat(ran.rc()).isEqualTo(3);
    }

    /// O-1224: the rows without a pair are the ones every other case here reads.
    @Test
    void aHostWithAnOverbookPair_isReadLikeOneWithout() throws Exception {
        sql("UPDATE hosts SET overbook_percent = 150, overbook_jobs = 6");

        var ran = check(release(builtArchive()), "--from", source.getContainerId());

        assertThat(ran.out()).contains("rows hosts read 1 of 1\n").contains("CHECK-ROWS OK ");
        assertThat(ran.rc()).isEqualTo(0);
    }

    @Test
    void aHostWhoseReportDoesNotDecode_isRefused() throws Exception {
        sql("UPDATE hosts SET report = '{\"x\":1}'::jsonb");

        var ran = check(release(builtArchive()), "--from", source.getContainerId());

        assertThat(ran.out()).contains("rows hosts read 0 of 1\n").contains("UNREADABLE hosts ").contains("CHECK-ROWS REFUSED ");
        assertThat(ran.rc()).isEqualTo(3);
    }

    @Test
    void rowsTheListsDoNotReturn_areRefusedByName_neverCountedAsRead() throws Exception {
        var answers = goodAnswers();
        answers.put("/api/v1/hosts", "[]");
        answers.put("/api/v1/tickets", "[" + listed(REBOOK) + "]");

        var ran = check(release(answering(answers)), "--from", source.getContainerId());

        assertThat(ran.out()).isEqualTo(HEADER + """
                rows open-for-agents read 0 of 0
                rows hosts read 0 of 1
                rows tickets read 2 of 3
                rows refusals read 0 of 1
                rows records read 3 of 3
                rows logs read 1 of 1
                rows logs-expired read 1 of 1
                rows accepts read 1 of 1
                UNREADABLE hosts h1 missing-from-list
                UNREADABLE refusals %s missing-from-list
                UNREADABLE tickets %s missing-from-list
                CHECK-ROWS REFUSED 3
                """.formatted(REFUSED, PLAIN));
        assertThat(ran.rc()).isEqualTo(3);
    }

    @Test
    void anAnswerThatHoldsNothing_isNotRun_neverOk() throws Exception {
        var record = goodAnswers();
        record.put("/api/v1/records/" + PLAIN, "null");
        var alarms = goodAnswers();
        alarms.put("/api/v1/alarms", "null");

        assertThat(check(release(answering(goodAnswers())), "--from", source.getContainerId()).rc()).as("<<control: the good answers pass>>").isZero();

        var noRecord = check(release(answering(record)), "--from", source.getContainerId());

        assertThat(noRecord.out()).endsWith("CHECK-ROWS NOT RUN rows neither read nor refused: records 2 of 3\n").doesNotContain("CHECK-ROWS OK");
        assertThat(noRecord.rc()).isEqualTo(4);

        var noAlarms = check(release(answering(alarms)), "--from", source.getContainerId());

        assertThat(noAlarms.out()).endsWith("CHECK-ROWS NOT RUN GET /api/v1/alarms answered 200 without a list\n").doesNotContain("CHECK-ROWS OK");
        assertThat(noAlarms.rc()).isEqualTo(4);
    }

    private static String listed(String id) {
        return "{\"id\":\"" + id + "\",\"state\":\"INGESTED\"}";
    }

    /// What a controller that reads every seeded row answers; the pruned log's 410 is a missing body.
    private static Map<String, String> goodAnswers() {
        var answers = new HashMap<String, String>();
        answers.put("/__terra/health/ready", "{}");
        answers.put("/api/v1/hosts", "[{\"name\":\"h1\"}]");
        answers.put("/api/v1/tickets", "[" + listed(PLAIN) + "," + listed(REBOOK) + "," + listed(REFUSED) + "]");
        for (var id : List.of(PLAIN, ORIGINAL, REBOOK)) {
            answers.put("/api/v1/tickets/" + id, listed(id));
            answers.put("/api/v1/records/" + id, "{}");
        }
        answers.put("/api/v1/tickets/" + PLAIN + "/log", "log");
        answers.put("/api/v1/accepts", "[{}]");
        answers.put("/api/v1/alarms", "[]");
        return answers;
    }

    /// A release whose controller answers each path with a fixed text, and 410 for any other.
    private Path answering(Map<String, String> answers) throws Exception {
        var zip = dir.resolve("answering.zip");
        var cases = new StringBuilder();
        answers.forEach((path, body) -> cases.append("case \"").append(path).append("\" -> \"").append(body.replace("\"", "\\\"")).append("\";\n"));
        try (var out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("bin/terra"));
            out.write("exec /opt/java/bin/java /app/Answers.java\n".getBytes(StandardCharsets.UTF_8));
            out.putNextEntry(new ZipEntry("Answers.java"));
            out.write("""
                    class Answers {
                        static String body(String path) {
                            return switch (path) {
                                %s
                                default -> null;
                            };
                        }

                        public static void main(String[] args) throws Exception {
                            var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress(8443), 50);
                            server.createContext("/", exchange -> {
                                var body = body(exchange.getRequestURI().getPath());
                                var bytes = (body == null ? "gone" : body).getBytes();
                                exchange.sendResponseHeaders(body == null ? 410 : 200, bytes.length);
                                exchange.getResponseBody().write(bytes);
                                exchange.close();
                            });
                            server.start();
                        }
                    }
                    """.formatted(cases).getBytes(StandardCharsets.UTF_8));
        }
        return zip;
    }

    private static Path builtArchive() throws IOException {
        try (var files = Files.list(Path.of("..", "temperd", "target"))) {
            var found = files.filter(p -> p.getFileName().toString().endsWith("-terra.zip")).toList();

            assertThat(found).as("<<exactly one Terra archive in temperd/target>>").hasSize(1);
            return found.getFirst();
        }
    }

    private Path release(Path zip) throws Exception {
        return release("release", SHA, zip);
    }

    private Path release(String name, String sha, Path zip) throws Exception {
        var release = Files.createDirectories(dir.resolve(name));
        Files.copy(zip, release.resolve("temperd-terra.zip"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(release.resolve("RELEASE-RECORD"),
                          "checkout head " + sha + " clean\nartifact " + sha256(Files.readAllBytes(zip)) + "  temperd-terra.zip\n");
        return release;
    }

    private Ran check(Path release, String... origin) throws Exception {
        return check(3, List.of(origin).contains("--dump") ? 7 : 6, release, origin);
    }

    /// A run that ends at the copy of the database: no controller was started, so no key was made.
    private Ran stoppedAtTheCopy(Path backup) throws Exception {
        return check(1, 0, release(builtArchive()), "--from", source.getContainerId(), "--backup", backup.toString());
    }

    private Ran check(int containers, int keys, Path release, String... origin) throws Exception {
        var shim = Files.createDirectories(dir.resolve("shim"));
        var argv = shim.resolve("argv");
        var env = shim.resolve("env");
        var docker = shim.resolve("docker");
        Files.writeString(docker, """
                #!/bin/bash
                echo "$*" >> '%s'
                prev=
                for a in "$@"; do [ "$prev" = --env-file ] && cat "$a" >> '%s'; prev=$a; done
                PATH=${PATH#*:} exec docker "$@"
                """.formatted(argv, env));
        Files.setPosixFilePermissions(docker, PosixFilePermissions.fromString("rwx------"));
        Files.deleteIfExists(argv);
        Files.writeString(env, "");
        // under target/, not the JVM's temp dir: the docker daemon must see the work dir it bind-mounts
        var tmp = Files.createDirectories(Path.of("target", "check-rows-tmp").toAbsolutePath());
        var before = rows();

        var command = new ArrayList<>(List.of("python3", Path.of("..", "..", "ops", "v2", "release", "check-rows").toString(), "--release",
                                              release.toString(), "--agents",
                                              release("agents", AGENTS_SHA, builtArchive()).toString(), "--java-home", System.getProperty("java.home")));
        command.addAll(List.of(origin));
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().put("PATH", shim + ":" + System.getenv("PATH"));
        builder.environment().put("TMPDIR", tmp.toString());
        var output = dir.resolve("output");
        var process = builder.redirectOutput(output.toFile()).start();
        assertThat(process.waitFor(10, TimeUnit.MINUTES)).as("<<check-rows ends>>").isTrue();
        var ran = new Ran(process.exitValue(), Files.readString(output));

        var calls = Files.readString(argv);
        var made = calls.lines().filter(line -> line.startsWith("run -d --name ")).map(line -> line.split(" ")[3]).toList();
        assertThat(made).as("<<the database, the controller of the agents' release and the new one>> %s", ran.out()).hasSize(containers);
        for (var name : made) {
            assertThat(new ProcessBuilder("docker", "inspect", name).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                                                                    .redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor())
                    .as("<<container %s is removed>>", name).isNotZero();
        }
        assertThat(rows()).as("<<the source holds the rows it held>>").isEqualTo(before);
        var secrets = Files.readString(env).lines()
                           .filter(line -> line.matches("(TERRA_API_KEYS__.*__KEY|POSTGRES_PASSWORD)=.*"))
                           .map(line -> line.substring(line.indexOf('=') + 1))
                           .toList();
        assertThat(secrets).as("<<three keys for each controller; only the empty database of a dump is given a password, a copy of the files has the source's>>")
                           .hasSize(keys);
        for (var secret : secrets) {
            assertThat(calls).doesNotContain(secret);
            assertThat(ran.out()).doesNotContain(secret);
        }
        return ran;
    }

    private Path backup() throws Exception {
        assertThat(source.execInContainer("sh", "-c", "pg_basebackup -U " + source.getUsername() + " -D - -Ft -X fetch -c fast > /tmp/base.tar").getExitCode())
                .isZero();
        var backup = dir.resolve("base.tar");
        source.copyFileFromContainer("/tmp/base.tar", backup.toString());
        return backup;
    }

    private record Member(String name, int header, int size) {
        int end() {
            return header + 512 + (size + 511) / 512 * 512;
        }
    }

    private static List<Member> members(byte[] tar) {
        var found = new ArrayList<Member>();
        for (var at = 0; at + 512 <= tar.length && tar[at] != 0; at = found.getLast().end()) {
            var name = new String(tar, at, 100, StandardCharsets.UTF_8);
            var size = new String(tar, at + 124, 11, StandardCharsets.UTF_8);
            found.add(new Member(name.substring(0, name.indexOf(0)), at, Integer.parseInt(size, 8)));
        }
        return found;
    }

    private static void zeroFirstBlock(Path backup, String table) throws IOException {
        var tar = Files.readAllBytes(backup);
        var member = members(tar).stream().filter(found -> found.name().equals(table)).findFirst().orElseThrow();
        assertThat(member.size()).as("<<the table has a block>>").isGreaterThanOrEqualTo(8192);
        Arrays.fill(tar, member.header() + 512, member.header() + 512 + 8192, (byte) 0);
        Files.write(backup, tar);
    }

    private static void withoutLastWalSegment(Path backup) throws IOException {
        var tar = Files.readAllBytes(backup);
        var member = members(tar).stream().filter(found -> found.name().matches("pg_wal/[0-9A-F]{24}")).max(Comparator.comparing(Member::name)).orElseThrow();
        try (var out = Files.newOutputStream(backup)) {
            out.write(tar, 0, member.header());
            out.write(tar, member.end(), tar.length - member.end());
        }
    }

    private List<String> rows() throws SQLException {
        var found = new ArrayList<String>();
        for (var table : List.of("hosts", "tickets", "records", "archives", "refusals", "accepts")) {
            found.add(table + " " + one("SELECT md5(COALESCE(string_agg(t::text, ',' ORDER BY t::text), '')) FROM " + table + " t"));
        }
        return found;
    }

    /// The record of `id` gets the pointer to `tar`, and the three places that hold its hash follow.
    private void archive(String id, byte[] tar) throws Exception {
        var old = one("SELECT hash FROM records WHERE id = '" + id + "'");
        var text = one("SELECT convert_from(raw, 'UTF8') FROM records WHERE id = '" + id + "'");
        var pointer = "\"archive\":{\"sha256\":\"" + sha256(tar) + "\",\"size\":" + tar.length + "}";
        var changed = text.contains("\"archive\":null") ? text.replace("\"archive\":null", pointer) : "{" + pointer + "," + text.substring(1);
        var raw = changed.getBytes(StandardCharsets.UTF_8);
        var hash = sha256(raw);

        sql("UPDATE records SET raw = decode('" + HexFormat.of().formatHex(raw) + "', 'hex'), hash = '" + hash + "' WHERE id = '" + id + "'");
        sql("UPDATE tickets SET sealed_hash = '" + hash + "', state_detail = replace(state_detail::text, '" + old + "', '" + hash
            + "')::jsonb WHERE id = '" + id + "'");
    }

    private byte[] tar(String log) throws Exception {
        var content = Files.createDirectories(dir.resolve("tar"));
        Files.writeString(content.resolve("log"), log);
        var out = dir.resolve("archive.tar");
        assertThat(new ProcessBuilder("tar", "--format=ustar", "-C", content.toString(), "-cf", out.toString(), "log").inheritIO().start().waitFor())
                .isZero();
        return Files.readAllBytes(out);
    }

    private static String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    private void sql(String sql) throws SQLException {
        try (var connection = DriverManager.getConnection(jdbc);
             var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private String one(String sql) throws SQLException {
        try (var connection = DriverManager.getConnection(jdbc);
             var statement = connection.createStatement();
             var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getString(1);
        }
    }
}
