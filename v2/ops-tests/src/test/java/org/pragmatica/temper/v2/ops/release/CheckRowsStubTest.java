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
import java.util.regex.Pattern;
import java.util.stream.Stream;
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
    private static final Path SCHEMA = Path.of("..", "temperd", "src", "main", "terra", "schema");
    private static final Pattern CREATE_TABLE = Pattern.compile("(?im)^\\s*CREATE TABLE (?:IF NOT EXISTS )?(\\w+)");
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private static final String HEADER = "release " + SHA + ", agents' release " + SHA + "\n";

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
                          *pg_terminate_backend*) ;;
                          *pg_database_size*) echo '["temper", "temper", 1000000]' ;;
                          *"df -Pk"*) echo 'Filesystem 1024-blocks Used Available Capacity Mounted on'
                                      echo "/dev/x 99999999 1 $(cat "$S/free" 2>/dev/null || echo 90000000) 1%% /var/lib/postgresql/data" ;;
                          *pg_basebackup*) if [ -e "$S/no-backup" ]; then printf PGDMP; echo 'could not read a file' >&2; exit 1; elif [ -e "$S/no-restore" ]; then exec head -c 50000000 /dev/zero; else printf PGDMP; fi ;;
                          *pg_verifybackup*) [ -e "$S/not-whole" ] && { echo 'pg_verifybackup: error: checksum mismatch for file "base/5/16384"' >&2; exit 1; } ;;
                          *"exec tar -x"*) [ -e "$S/keep-input" ] && { cat > "$S/unpacked"; exit 0; }; [ -e "$S/no-restore" ] && { echo 'No space left on device' >&2; exit 1; }; cat > /dev/null ;;
                        esac ;;
                  ps) cat "$S/leftovers" 2>/dev/null ;;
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
                                List.of("--release", rel, "--agents", rel, "--dump", "f", "--image", "i", "--backup", "b"),
                                List.of("--release", rel, "--agents", rel, "--from", "-rf"),
                                List.of("--release", rel, "--agents", rel, "--from", "a b"))) {
            var ran = check(args);

            assertThat(ran.out()).as("%s", args).contains("CHECK-ROWS NOT RUN usage");
            assertThat(ran.rc()).as("%s", args).isEqualTo(4);
        }
        assertThat(stub.resolve("argv")).doesNotExist();
    }

    /// A table with rows that the script does not name makes every later update NOT RUN, so a migration that adds a table names it there too.
    @Test
    void everyTableOfTheMigrations_isKnownToTheScript() throws Exception {
        var script = Files.readString(SCRIPT);
        var created = new ArrayList<String>();
        try (var files = Files.newDirectoryStream(SCHEMA, "*.sql")) {
            for (var file : files) {
                CREATE_TABLE.matcher(Files.readString(file)).results().map(found -> found.group(1)).forEach(created::add);
            }
        }

        assertThat(created).contains("tickets", "records");
        assertThat(created).allSatisfy(table -> assertThat(script).contains("\n    \"" + table + "\": \""));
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

        assertThat(ran.out()).isEqualTo(HEADER + "CHECK-ROWS NOT RUN no docker\n");
        assertThat(ran.rc()).isEqualTo(4);
        assertThat(files(tmp)).isEmpty();
    }

    @Test
    void aControllerThatStops_isNotRun_removesExactlyItsOwnContainers_andShowsNoKey() throws Exception {
        var ran = check(from("live-pg"));

        assertThat(ran.out()).startsWith(HEADER + "CHECK-ROWS NOT RUN the controller of " + SHA + " did not start").contains("<secret>");
        assertThat(ran.rc()).isEqualTo(4);
        assertRemovedWhatItMade(2);
        assertNoSecret(ran.out());
        var calls = Files.readAllLines(stub.resolve("argv"));
        assertThat(calls.stream().filter(line -> line.contains("live-pg")))
                .as("<<the source is only inspected, measured and copied>>")
                .hasSize(3)
                .allMatch(line -> line.startsWith("inspect --format {{.Image}} ") || line.matches("exec live-pg sh -c exec psql .*SELECT json_build_array\\(current_user, current_database\\(\\), .*\"")
                                  || line.matches("exec -e PGAPPNAME=check-rows-[0-9a-f]{12} live-pg sh -c exec pg_basebackup .* -D - -Ft -X fetch -c fast"));
        assertThat(calls.stream().filter(line -> line.matches("run -d --name \\S+-pg .*")))
                .as("<<the copy listens on its own loopback, and archives nothing>>")
                .singleElement().asString().contains(" -c listen_addresses=127.0.0.1 -c archive_mode=off");
        assertThat(calls.stream().filter(line -> line.startsWith("run "))).allMatch(line -> line.contains("--label org.pragmatica.temper.check-rows.owner="));
        assertThat(calls.stream().filter(line -> line.startsWith("run ") && line.contains(" -p "))).allMatch(line -> line.contains("-p 127.0.0.1::8443 "));
    }

    @Test
    void keep_leavesTheContainers_andPrintsTheirNames() throws Exception {
        var args = new ArrayList<>(from("live-pg"));
        args.add("--keep");

        var ran = check(args);

        assertThat(ran.rc()).isEqualTo(4);
        assertThat(ran.out()).containsPattern("KEPT container check-rows-[0-9a-f]{12}-agents-ctl\n").containsPattern("KEPT container check-rows-[0-9a-f]{12}-pg\n");
        assertThat(Files.readString(stub.resolve("argv"))).doesNotContain("rm -f").doesNotContain("check-rows.owner=");
    }

    @Test
    void tooLittleFreeSpace_isNotRun_beforeTheSourceIsCopied() throws Exception {
        Files.writeString(stub.resolve("free"), "1050000");

        var ran = check(from("live-pg"));

        assertThat(ran.out()).isEqualTo(HEADER + "CHECK-ROWS NOT RUN not enough free space for the copy: 1025 MiB free, 1025 MiB needed\n");
        assertThat(ran.rc()).isEqualTo(4);
        assertThat(Files.readString(stub.resolve("argv"))).doesNotContain("pg_basebackup");
        assertRemovedWhatItMade(1);
    }

    @Test
    void aFailedCopy_isNamedFirst_withItsReason_andTheBackupInTheSourceIsEnded() throws Exception {
        Files.writeString(stub.resolve("no-restore"), "");

        var ran = check(from("live-pg"));

        assertThat(ran.out()).startsWith(HEADER + "CHECK-ROWS NOT RUN unpacking into the copy failed (rc 1): No space left on device; pg_basebackup in live-pg ended with rc ");
        assertThat(ran.rc()).isEqualTo(4);
        var calls = Files.readString(stub.resolve("argv"));
        var tag = calls.lines().filter(line -> line.startsWith("run -d --name ")).map(line -> line.split(" ")[3].replaceFirst("-pg$", "")).findFirst().orElseThrow();
        assertThat(calls.lines().filter(line -> line.contains("pg_terminate_backend")))
                .singleElement().asString().startsWith("exec live-pg sh -c exec psql ").endsWith("application_name = '" + tag + "'");
        assertRemovedWhatItMade(1);
    }

    @Test
    void aBackupThatFails_isNotRun_andTheUnpackedPartIsNeverStarted() throws Exception {
        Files.writeString(stub.resolve("no-backup"), "");

        var ran = check(from("live-pg"));

        assertThat(ran.out()).isEqualTo(HEADER + "CHECK-ROWS NOT RUN pg_basebackup in live-pg ended with rc 1: could not read a file\n");
        assertThat(ran.rc()).isEqualTo(4);
        assertThat(Files.readString(stub.resolve("argv"))).contains("exec tar -x").doesNotContain("pg_hba.conf");
        assertRemovedWhatItMade(1);
    }

    @Test
    void aBackupAlreadyTaken_isWhatTheCopyIsMadeFrom_andNoSecondOneIsTaken() throws Exception {
        Files.writeString(stub.resolve("keep-input"), "");
        var backup = Files.writeString(dir.resolve("base.tar"), "the backup");

        var ran = check(withBackup(backup.toString()));

        assertThat(stub.resolve("unpacked")).hasContent("the backup");
        assertThat(Files.readString(stub.resolve("argv"))).doesNotContain("pg_basebackup").contains("pg_hba.conf");
        assertThat(ran.out()).doesNotContain("cannot read the backup");
    }

    @Test
    void aBackupThatCannotBeUsed_isNotRun_andNoneIsTakenInItsPlace() throws Exception {
        var backup = Files.writeString(dir.resolve("base.tar"), "the backup");

        for (var missing : List.of(dir.resolve("none.tar").toString(), "")) {
            var ran = check(withBackup(missing));

            assertThat(ran.out()).startsWith(HEADER + "CHECK-ROWS NOT RUN cannot read the backup: ");
            assertThat(ran.rc()).isEqualTo(4);
        }
        Files.writeString(stub.resolve("no-restore"), "");
        var ran = check(withBackup(backup.toString()));

        assertThat(ran.out()).isEqualTo(HEADER + "CHECK-ROWS NOT RUN unpacking into the copy failed (rc 1): No space left on device\n");
        assertThat(ran.rc()).isEqualTo(4);
        assertThat(Files.readString(stub.resolve("argv"))).doesNotContain("pg_basebackup").doesNotContain("pg_hba.conf");
    }

    @Test
    void aBackupThatIsNotWhole_isNotRun_andTheCopyIsNeverStarted() throws Exception {
        Files.writeString(stub.resolve("not-whole"), "");
        var backup = Files.writeString(dir.resolve("base.tar"), "the backup");

        for (var args : List.of(from("live-pg"), withBackup(backup.toString()))) {
            Files.deleteIfExists(stub.resolve("argv"));
            var ran = check(args);

            assertThat(ran.out()).isEqualTo(HEADER + "CHECK-ROWS NOT RUN the backup is not whole: pg_verifybackup failed (rc 1): "
                                            + "pg_verifybackup: error: checksum mismatch for file \"base/5/16384\"\n");
            assertThat(ran.rc()).isEqualTo(4);
            assertThat(Files.readString(stub.resolve("argv"))).doesNotContain("pg_hba.conf");
            assertRemovedWhatItMade(1);
        }
    }

    private List<String> withBackup(String path) {
        return Stream.concat(from("live-pg").stream(), Stream.of("--backup", path)).toList();
    }

    @Test
    void whatAKilledRunLeft_isRemoved_andARunThatMayStillLiveIsNot() throws Exception {
        var boot = Files.readString(Path.of("/proc/sys/kernel/random/boot_id")).strip();
        var space = Files.readSymbolicLink(Path.of("/proc/self/ns/pid")).toString();
        var self = ProcessHandle.current().pid();
        var stat = Files.readString(Path.of("/proc/self/stat"));
        var start = stat.substring(stat.lastIndexOf(')') + 2).split(" ")[19];
        var old = Files.createDirectories(dir.resolve("check-rows-0123"));
        var live = Files.createDirectories(dir.resolve("check-rows-4567"));
        var foreign = Files.createDirectories(dir.resolve("somebody-elses"));
        Files.writeString(old.resolve("ctl.env"), "key");
        Files.writeString(stub.resolve("leftovers"), String.join("\n",
                                                                 "otherboot\tb,pid:[1]," + self + "," + start + "\t" + old,
                                                                 "pidgone\t" + boot + "," + space + ",99999999,1\t" + foreign,
                                                                 "pidusedagain\t" + boot + "," + space + "," + self + ",1\t" + old,
                                                                 "running\t" + boot + "," + space + "," + self + "," + start + "\t" + live,
                                                                 "otherspace\t" + boot + ",pid:[1],99999999,1\t" + live,
                                                                 ""));

        var ran = check(from("live-pg"));

        assertThat(Files.readAllLines(stub.resolve("argv")).stream().filter(line -> line.startsWith("rm -f -v ") && !line.contains("check-rows-")))
                .containsExactly("rm -f -v otherboot", "rm -f -v pidgone", "rm -f -v pidusedagain");
        assertThat(ran.out()).startsWith(HEADER + "removed the leftover container otherboot of a killed run\n");
        assertThat(old).doesNotExist();
        assertThat(live).exists();
        assertThat(foreign).exists();
    }

    @Test
    void aSignal_removesTheContainerAndTheWorkDir() throws Exception {
        Files.writeString(stub.resolve("slow"), "");
        var process = HermeticProcess.start(builder(from("live-pg"), stub + ":/usr/bin:/bin"));
        var until = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!Files.exists(stub.resolve("waiting")) && System.nanoTime() < until) {
            Thread.sleep(50);
        }
        assertThat(stub.resolve("waiting")).exists();

        process.destroy();

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(Files.readString(dir.resolve("output"))).isEqualTo(HEADER + "CHECK-ROWS NOT RUN stopped by SIGTERM\n");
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

        assertThat(secrets).as("<<three keys; a copy of the files needs no password>>").hasSize(3);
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
        var process = HermeticProcess.start(builder(args, path));

        assertThat(process.waitFor(2, TimeUnit.MINUTES)).as("<<check-rows ends>>").isTrue();
        return new Ran(process.exitValue(), Files.readString(dir.resolve("output")));
    }
}
