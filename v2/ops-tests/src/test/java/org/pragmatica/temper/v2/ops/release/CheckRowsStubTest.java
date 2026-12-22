package org.pragmatica.temper.v2.ops.release;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `ops/v2/release/check-rows` (#556 rule 3) with a stub `docker`: arguments, the NOT RUN answers (rc 4, never 0), the cleanup by this
/// run's own names, and no key in argv or output. The reads themselves are e2e-tests' `CheckRowsEndToEndTest`.
class CheckRowsStubTest {
    private static final Path SCRIPT = Path.of("..", "..", "ops", "v2", "release", "check-rows");
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    @TempDir
    Path dir;

    private Path stub;
    private Path release;
    private Path tmp;
    private Path javaHome;

    private record Ran(int rc, String out) {}

    @BeforeEach
    void stubbed() throws Exception {
        stub = Files.createDirectories(dir.resolve("stub"));
        tmp = Files.createDirectories(dir.resolve("tmp"));
        release = Files.createDirectories(dir.resolve("release"));
        javaHome = dir.resolve("jdk");
        Files.createDirectories(javaHome.resolve("bin"));
        Files.writeString(javaHome.resolve("bin/java"), "");
        var zip = release.resolve("temperd-terra.zip");
        try (var out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("bin/terra"));
            out.write("exit 1\n".getBytes(StandardCharsets.UTF_8));
        }
        var sum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(zip)));
        Files.writeString(release.resolve("RELEASE-RECORD"), "checkout head " + SHA + " clean\nartifact " + sum + "  temperd-terra.zip\n");
        // `logs` prints the env files it saw, so a log tail that is not scrubbed shows a key in the output
        var docker = stub.resolve("docker");
        Files.writeString(docker, """
                #!/bin/bash
                S='%s'
                echo "$*" >> "$S/argv"
                case "$1" in
                  run) prev=; for a in "$@"; do [ "$prev" = --env-file ] && cat "$a" >> "$S/env"; prev=$a; done ;;
                  inspect) case "$3" in *Image*) echo sha256:abc ;; *) case "$4" in *-ctl) echo false ;; *) echo true ;; esac ;; esac ;;
                  exec) case "$*" in
                          *pg_isready*) [ -e "$S/slow" ] && { : > "$S/waiting"; exec sleep 60; } ;;
                          *pg_dump*) printf PGDMP ;;
                          *pg_restore*) cat > /dev/null ;;
                        esac ;;
                  port) echo 127.0.0.1:1 ;;
                  logs) tr '\\n' ' ' < "$S/env" ;;
                esac
                exit 0
                """.formatted(stub));
        Files.setPosixFilePermissions(docker, PosixFilePermissions.fromString("rwx------"));
    }

    @Test
    void badArguments_areNotRun_andDockerIsNeverAsked() throws Exception {
        var rel = release.toString();

        for (var args : List.of(List.<String> of(),
                                List.of("--release", rel),
                                List.of("--release", rel, "--from", "pg"),
                                List.of("--release", rel, "--agents", rel, "--from", "pg", "--dump", "f", "--image", "i"),
                                List.of("--release", rel, "--agents", rel, "--dump", "f"),
                                List.of("--release", rel, "--agents", rel, "--from", "pg", "--image", "i"),
                                List.of("--release", rel, "--agents", rel, "--from", "-rf"),
                                List.of("--release", rel, "--agents", rel, "--from", "a b"))) {
            var ran = check(args);

            assertThat(ran.out()).as("%s", args).contains("CHECK-ROWS NOT RUN usage");
            assertThat(ran.rc()).as("%s", args).isEqualTo(4);
        }
        assertThat(stub.resolve("argv")).doesNotExist();
    }

    @Test
    void aZipThatIsNotTheRecordedOne_isNotRun_beforeAnyContainer() throws Exception {
        Files.writeString(release.resolve("temperd-terra.zip"), "other bytes");

        var ran = check(from("pg"));

        assertThat(ran.out()).startsWith("CHECK-ROWS NOT RUN ").contains("not the bytes");
        assertThat(ran.rc()).isEqualTo(4);
        assertThat(stub.resolve("argv")).doesNotExist();
    }

    @Test
    void anAgentsReleaseWithoutARecord_isNotRun_beforeAnyContainer() throws Exception {
        var ran = check(List.of("--release", release.toString(), "--agents", tmp.toString(), "--from", "pg", "--java-home", javaHome.toString()));

        assertThat(ran.out()).startsWith("CHECK-ROWS NOT RUN cannot read the release").contains("RELEASE-RECORD");
        assertThat(ran.rc()).isEqualTo(4);
        assertThat(stub.resolve("argv")).doesNotExist();
    }

    @Test
    void noDocker_isNotRun() throws Exception {
        Files.delete(stub.resolve("docker"));

        var ran = check(from("pg"), stub.toString());

        assertThat(ran.out()).isEqualTo("CHECK-ROWS NOT RUN no docker\n");
        assertThat(ran.rc()).isEqualTo(4);
        assertThat(files(tmp)).isEmpty();
    }

    @Test
    void aControllerThatStops_isNotRun_removesExactlyItsOwnContainers_andShowsNoKey() throws Exception {
        var ran = check(from("live-pg"));

        assertThat(ran.out()).startsWith("CHECK-ROWS NOT RUN the controller of " + SHA + " did not start").contains("<secret>");
        assertThat(ran.rc()).isEqualTo(4);
        assertRemovedWhatItMade(2);
        assertNoSecret(ran.out());
        var calls = Files.readAllLines(stub.resolve("argv"));
        assertThat(calls.stream().filter(line -> line.contains("live-pg")))
                .as("<<the source is only inspected and dumped>>")
                .allMatch(line -> line.startsWith("inspect --format {{.Image}} ") || line.startsWith("exec live-pg sh -c exec pg_dump "));
        assertThat(calls.stream().filter(line -> line.startsWith("run ") && line.contains(" -p "))).allMatch(line -> line.contains("-p 127.0.0.1::8443 "));
    }

    @Test
    void keep_leavesTheContainers_andPrintsTheirNames() throws Exception {
        var args = new ArrayList<>(from("live-pg"));
        args.add("--keep");

        var ran = check(args);

        assertThat(ran.rc()).isEqualTo(4);
        assertThat(ran.out()).containsPattern("KEPT container check-rows-[0-9a-f]{12}-agents-ctl\n").containsPattern("KEPT container check-rows-[0-9a-f]{12}-pg\n");
        assertThat(Files.readString(stub.resolve("argv"))).doesNotContain("rm -f");
    }

    @Test
    void aSignal_removesTheContainerAndTheWorkDir() throws Exception {
        Files.writeString(stub.resolve("slow"), "");
        var process = builder(from("live-pg"), stub + ":/usr/bin:/bin").start();
        var until = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!Files.exists(stub.resolve("waiting")) && System.nanoTime() < until) {
            Thread.sleep(50);
        }
        assertThat(stub.resolve("waiting")).exists();

        process.destroy();

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(Files.readString(dir.resolve("output"))).isEqualTo("CHECK-ROWS NOT RUN stopped by SIGTERM\n");
        assertThat(process.exitValue()).isEqualTo(4);
        assertRemovedWhatItMade(1);
    }

    private void assertRemovedWhatItMade(int count) throws IOException {
        var calls = Files.readAllLines(stub.resolve("argv"));
        var made = calls.stream().filter(line -> line.startsWith("run -d --name ")).map(line -> line.split(" ")[3]).toList();
        var removed = calls.stream().filter(line -> line.startsWith("rm ")).toList();

        assertThat(made).hasSize(count).allMatch(name -> name.startsWith("check-rows-"));
        assertThat(removed).containsExactlyInAnyOrderElementsOf(made.stream().map(name -> "rm -f -v " + name).toList());
        assertThat(files(tmp)).as("<<the work dir is gone>>").isEmpty();
    }

    private void assertNoSecret(String output) throws IOException {
        var secrets = Files.readAllLines(stub.resolve("env"))
                           .stream()
                           .filter(line -> line.matches("(TERRA_API_KEYS__.*__KEY|POSTGRES_PASSWORD)=.*"))
                           .map(line -> line.substring(line.indexOf('=') + 1))
                           .toList();

        assertThat(secrets).hasSize(4);
        for (var secret : secrets) {
            assertThat(output).doesNotContain(secret);
            assertThat(Files.readString(stub.resolve("argv"))).doesNotContain(secret);
        }
    }

    private static List<Path> files(Path directory) throws IOException {
        try (var found = Files.list(directory)) {
            return found.toList();
        }
    }

    private List<String> from(String container) {
        return List.of("--release", release.toString(), "--agents", release.toString(), "--from", container, "--java-home", javaHome.toString());
    }

    private ProcessBuilder builder(List<String> args, String path) {
        var command = new ArrayList<>(List.of("/usr/bin/python3", SCRIPT.toString()));
        command.addAll(args);

        return HermeticProcess.builder(command, Map.of("PATH", path, "TMPDIR", tmp.toString()))
                              .redirectErrorStream(true)
                              .redirectOutput(dir.resolve("output").toFile());
    }

    private Ran check(List<String> args) throws Exception {
        return check(args, stub + ":/usr/bin:/bin");
    }

    private Ran check(List<String> args, String path) throws Exception {
        var process = builder(args, path).start();

        assertThat(process.waitFor(2, TimeUnit.MINUTES)).as("<<check-rows ends>>").isTrue();
        return new Ran(process.exitValue(), Files.readString(dir.resolve("output")));
    }
}
