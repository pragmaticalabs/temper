package org.pragmatica.temper.v2.e2e;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/// `check-rows` stopped, or its copy failed, in the middle of the copying: the pg_basebackup inside the source has to end with it, and a
/// migration of the live database must not wait. The source gets a tenth of a processor, so that the copying is still going on when the
/// test acts on it.
class CheckRowsCopyTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private final PostgreSQLContainer<?> source = new PostgreSQLContainer<>("postgres:16");

    @TempDir
    Path dir;

    private String jdbc;
    private Path tmp;

    @BeforeEach
    void seed() throws Exception {
        source.start();
        jdbc = source.getJdbcUrl() + "&user=" + source.getUsername() + "&password=" + source.getPassword();
        try (var c = DriverManager.getConnection(jdbc); var s = c.createStatement()) {
            s.execute("CREATE TABLE big AS SELECT g, (SELECT string_agg(md5(random()::text || g || i), '') FROM generate_series(1, 300) i) AS t"
                      + " FROM generate_series(1, 60000) g");
        }
        docker("update", "--cpus", "0.1", source.getContainerId());
    }

    @AfterEach
    void stop() {
        source.stop();
    }

    @Test
    void sigterm_inTheMiddleOfTheCopy_leavesNoBackupInTheSource() throws Exception {
        var process = started();
        awaitBackup();
        process.destroy();
        after("sigterm", process);
    }

    @Test
    void aFailedCopy_leavesNoBackupInTheSource() throws Exception {
        var process = started();
        awaitBackup();
        // only this run's own copy: other runs may share the docker daemon
        String tag;
        try (var work = Files.list(tmp)) {
            tag = work.map(path -> path.getFileName().toString()).filter(name -> name.matches("check-rows-[0-9a-f]{12}-.*")).findFirst().orElseThrow()
                      .substring(0, "check-rows-0123456789ab".length());
        }
        docker("kill", tag + "-pg");
        after("copy-failed", process);
    }

    private static void docker(String... args) throws Exception {
        var command = Stream.concat(Stream.of("docker"), Stream.of(args)).toList();
        assertThat(new ProcessBuilder(command).inheritIO().start().waitFor()).as("%s", command).isZero();
    }

    private void after(String arm, Process process) throws Exception {
        assertThat(process.waitFor(5, TimeUnit.MINUTES)).isTrue();
        assertThat(process.exitValue()).as("<<%s>> %s", arm, Files.readString(dir.resolve("output"))).isEqualTo(4);
        docker("update", "--cpus", "2", source.getContainerId());
        try (var c = DriverManager.getConnection(jdbc); var s = c.createStatement()) {
            s.execute("SET lock_timeout = '5s'");
            assertThatCode(() -> s.execute("ALTER TABLE big ADD COLUMN x int")).as("<<%s: a migration of the source does not wait>>", arm).doesNotThrowAnyException();
        }
        assertThat(one("SELECT count(*) FROM pg_stat_activity WHERE backend_type = 'walsender'")).as("<<%s: backups left>>", arm).isEqualTo("0");
    }

    private void awaitBackup() throws Exception {
        var until = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        while (!one("SELECT count(*) FROM pg_stat_activity WHERE backend_type = 'walsender'").equals("1")) {
            assertThat(System.nanoTime()).as("<<the backup is seen>>").isLessThan(until);
            Thread.sleep(20);
        }
    }

    private Process started() throws Exception {
        var release = Files.createDirectories(dir.resolve("release"));
        var zip = release.resolve("temperd-terra.zip");
        try (var out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("bin/terra"));
            out.write("exit 1\n".getBytes(StandardCharsets.UTF_8));
        }
        var sum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(zip)));
        Files.writeString(release.resolve("RELEASE-RECORD"), "checkout head " + SHA + " clean\nartifact " + sum + "  temperd-terra.zip\n");
        var builder = new ProcessBuilder("python3", Path.of("..", "..", "ops", "v2", "release", "check-rows").toString(), "--release", release.toString(),
                                         "--agents", release.toString(), "--from", source.getContainerId(), "--java-home",
                                         System.getProperty("java.home")).redirectErrorStream(true);
        tmp = Files.createTempDirectory(Files.createDirectories(Path.of("target", "check-rows-tmp").toAbsolutePath()), "copy");
        builder.environment().put("TMPDIR", tmp.toString());
        return builder.redirectOutput(dir.resolve("output").toFile()).start();
    }

    private String one(String sql) throws Exception {
        try (var c = DriverManager.getConnection(jdbc); var s = c.createStatement(); var r = s.executeQuery(sql)) {
            r.next();
            return r.getString(1);
        }
    }
}
