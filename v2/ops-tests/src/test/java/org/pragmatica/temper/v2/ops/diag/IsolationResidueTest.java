package org.pragmatica.temper.v2.ops.diag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `ops/v2/diag/isolation-residue` (temper#325): a dry run names what the retired isolation layer left and changes nothing; a live run
/// leaves none of it, and removes nothing at all while the installed agent still needs the cron and at allow files or the account is not
/// one the provisioner made.
class IsolationResidueTest {
    private static final Path SCRIPT = Path.of("..", "..", "ops", "v2", "diag", "isolation-residue").toAbsolutePath().normalize();
    private static final String FENCE_CLASS = "org/pragmatica/temper/v2/agent/drift/EntryPoints.class";
    private static final List<String> FILES = List.of("etc/sudoers.d/temper-gate",
                                                      "etc/temper/host-gates.rows",
                                                      "etc/temper/admins",
                                                      "etc/temper/exceptions",
                                                      "etc/temper/seed-stage",
                                                      "etc/temper/drift-baseline.json",
                                                      "etc/cron.allow",
                                                      "etc/at.allow");

    private static final String UPDATER = "usr/local/lib/temper-v2/install/temper-update";

    @TempDir
    Path dir;
    private Path root;

    private record Outcome(int exit, String stdout, String stderr) {}

    @BeforeEach
    void aHostWithEveryItem() throws IOException {
        root = Files.createDirectory(dir.resolve("root"));

        for (var file : FILES) {
            write(file, "root\naether\n");
        }
        write("etc/passwd", "root:x:0:0:root:/root:/bin/bash\ntemper:x:990:990::/home/temper:/bin/bash\ntpc:x:991:991::/home/tpc:/usr/sbin/nologin\n");
        write("etc/temper/provisioned", "temper 990\ntpc 991\n");
        write("etc/temper/ledger", "kept\n");
        Files.setPosixFilePermissions(write("usr/sbin/userdel",
                                            "#!/bin/sh\ngrep -v \"^$1:\" '" + root + "/etc/passwd' > '" + root + "/p' && mv '" + root + "/p' '" + root + "/etc/passwd'\n"),
                                      PosixFilePermissions.fromString("rwxr-xr-x"));
        agent("org/pragmatica/temper/v2/agent/drift/Drift.class");
        write(UPDATER, Files.readString(SCRIPT.resolveSibling("../install/temper-update")));
    }

    @Test
    void aDryRunNamesEveryItemAndChangesNothing() throws Exception {
        var before = snapshot();
        var outcome = run();

        assertThat(outcome.exit()).as(outcome.stderr()).isZero();
        FILES.forEach(file -> assertThat(outcome.stdout()).contains("present  /" + file + "\n"));
        assertThat(outcome.stdout()).contains("present  account tpc (uid 991)\n", "| aether\n", "dry run: 9 present, nothing removed\n");
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void aLiveRunLeavesNoneOfItAndKeepsTheRest() throws Exception {
        var outcome = run("--live");

        assertThat(outcome.exit()).as(outcome.stderr()).isZero();
        assertThat(outcome.stdout()).endsWith("live run: 0 left\n");
        FILES.forEach(file -> assertThat(root.resolve(file)).doesNotExist());
        assertThat(root.resolve("etc/passwd")).content().contains("temper:x:990").doesNotContain("tpc");
        assertThat(root.resolve("etc/temper/ledger")).hasContent("kept");
        assertThat(root.resolve("etc/temper/provisioned")).hasContent("temper 990");

        var again = run("--live");

        assertThat(again.exit()).as(again.stderr()).isZero();
        assertThat(again.stdout()).doesNotContain("removed", "present");
    }

    @Test
    void aLiveRunRemovesNothingWhileTheAgentStillAsksForTheRefusal() throws Exception {
        agent(FENCE_CLASS);
        assertRefused("install a newer agent first");
    }

    @Test
    void aLiveRunRemovesNothingWhenTheAgentCannotBeRead() throws Exception {
        write("home/temper/.temper/agent-abc/agent.jar", "not a jar");
        assertRefused("jar cannot be read");
    }

    @Test
    void aLiveRunRemovesNothingWhileTheUpdaterNeedsTheAllowFiles() throws Exception {
        write(UPDATER, "Both allow-lists must exist\n");
        assertRefused("update the host first");
    }

    @Test
    void aLiveRunRemovesNothingWhenTheAccountIsNotTheProvisioners() throws Exception {
        write("etc/temper/provisioned", "temper 990\ntpc 1234\n");
        assertRefused("is not recorded");
    }

    @Test
    void aFailedRemovalOfTheAccountIsReportedAsLeft() throws Exception {
        write("usr/sbin/userdel", "#!/bin/sh\nexit 8\n");
        var outcome = run("--live");

        assertThat(outcome.exit()).isEqualTo(1);
        assertThat(outcome.stdout()).contains("FAILED   userdel tpc: exit 8\n").endsWith("live run: 1 left\n");
    }

    private void assertRefused(String reason) throws Exception {
        var before = snapshot();
        var outcome = run("--live");

        assertThat(outcome.exit()).isEqualTo(3);
        assertThat(outcome.stderr()).contains("REFUSED: ", reason);
        assertThat(snapshot()).isEqualTo(before);
    }

    private Path write(String path, String text) throws IOException {
        var file = root.resolve(path);

        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }

    private void agent(String className) throws IOException {
        var home = Files.createDirectories(root.resolve("home/temper/.temper/agent-abc")).getParent();

        try (var jar = new ZipOutputStream(Files.newOutputStream(home.resolve("agent-abc/agent.jar")))) {
            jar.putNextEntry(new ZipEntry(className));
            jar.closeEntry();
        }
        Files.deleteIfExists(home.resolve("agent"));
        Files.createSymbolicLink(home.resolve("agent"), Path.of("/home/temper/.temper/agent-abc"));
    }

    private List<String> snapshot() throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(Files::isRegularFile)
                        .sorted()
                        .map(IsolationResidueTest::line)
                        .toList();
        }
    }

    private static String line(Path file) {
        try {
            return file + " " + java.util.Arrays.hashCode(Files.readAllBytes(file));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private Outcome run(String... options) throws IOException, InterruptedException {
        var out = dir.resolve("out.txt");
        var err = dir.resolve("err.txt");
        var command = Stream.concat(Stream.of("python3", "-I", SCRIPT.toString(), "--root", root.toString()), Stream.of(options)).toList();
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));

        builder.environment().put("PATH", "/usr/bin:/bin");
        var rc = HermeticProcess.start(builder.redirectOutput(out.toFile()).redirectError(err.toFile())).waitFor();

        return new Outcome(rc, Files.readString(out), Files.readString(err));
    }
}
