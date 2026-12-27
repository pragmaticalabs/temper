package org.pragmatica.temper.v2.ops.release;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `v2/temperd/release-sha256.sh TARGET OUT` (INSTALL C1): the build-side release file `RELEASE-<TIP>.sha256` over the terra archive. TIP is the commit of the checkout the
/// script lives in. The script copies the one `*-terra.zip` of TARGET to `OUT/temperd-terra.zip` and writes `<sha256>  temperd-terra.zip`, so the file is what `sha256sum -c` reads.
class ReleaseShaTest {
    static final Path SCRIPT = Path.of("..", "temperd", "release-sha256.sh").toAbsolutePath().normalize();

    @TempDir
    Path tmp;

    Path repo;
    Path target;
    Path out;
    String tip;

    @BeforeEach
    void checkout() throws Exception {
        repo = Files.createDirectories(tmp.resolve("repo/v2/temperd"));
        target = Files.createDirectories(tmp.resolve("repo/v2/temperd/target"));
        out = tmp.resolve("out");
        Files.copy(SCRIPT, repo.resolve("release-sha256.sh"));
        Files.setPosixFilePermissions(repo.resolve("release-sha256.sh"), PosixFilePermissions.fromString("rwxr-xr-x"));
        git("init", "-q", "-b", "main");
        git("config", "gc.auto", "0");
        git("config", "maintenance.auto", "false");
        git("config", "gc.autoDetach", "false");
        git("add", "v2/temperd/release-sha256.sh");
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "fixture");
        tip = git("rev-parse", "HEAD").out().trim();
    }

    private ReleaseFixture.Out git(String... args) throws Exception {
        var command = new ArrayList<String>(List.of("git", "-C", tmp.resolve("repo").toString()));

        command.addAll(List.of(args));
        return exec(command);
    }

    private static ReleaseFixture.Out exec(List<String> command) throws Exception {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command)).redirectErrorStream(true);

        builder.environment().put("PATH", "/usr/bin:/bin:/usr/local/bin");

        var process = HermeticProcess.start(builder);
        var said = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        return new ReleaseFixture.Out(process.waitFor(), said);
    }

    private ReleaseFixture.Out script() throws Exception {
        return exec(List.of("/bin/sh", repo.resolve("release-sha256.sh").toString(), target.toString(), out.toString()));
    }

    @Test
    void writesTheReleaseFileOverTheArchiveAtTheCheckoutsCommit() throws Exception {
        var bytes = "PK-fixture-archive".getBytes();

        Files.write(target.resolve("temperd-0.1.0-SNAPSHOT-terra.zip"), bytes);

        var run = script();

        assertThat(run.rc()).as(run.out()).isEqualTo(0);
        assertThat(out.resolve("temperd-terra.zip")).as("<<the archive the install is given>>").hasBinaryContent(bytes);
        assertThat(out.resolve("RELEASE-" + tip + ".sha256")).hasContent(ReleaseFixture.sha256(bytes) + "  temperd-terra.zip\n");
    }

    @Test
    void noArchiveOrTwoIsRefusedAndWritesNothing() throws Exception {
        assertThat(script().rc()).as("<<no archive>>").isNotEqualTo(0);
        assertThat(out).doesNotExist();

        Files.write(target.resolve("a-terra.zip"), new byte[] {1});
        Files.write(target.resolve("b-terra.zip"), new byte[] {2});
        assertThat(script().rc()).as("<<two archives: which one is the release>>").isNotEqualTo(0);
        assertThat(out).doesNotExist();
    }

    @Test
    void aScriptOutsideAGitCheckoutIsRefused() throws Exception {
        var lone = Files.createDirectories(tmp.resolve("lone"));

        Files.copy(SCRIPT, lone.resolve("release-sha256.sh"));
        Files.write(target.resolve("a-terra.zip"), new byte[] {1});

        var run = exec(List.of("/bin/sh", lone.resolve("release-sha256.sh").toString(), target.toString(), out.toString()));

        assertThat(run.rc()).as("<<no commit: no release file>> " + run.out()).isNotEqualTo(0);
        assertThat(out).doesNotExist();
    }

    @Test
    void aTreeWithAModifiedTrackedFileIsRefusedAndWritesNothing() throws Exception {
        Files.writeString(repo.resolve("pom.xml"), "<project/>\n");
        git("add", "v2/temperd/pom.xml");
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "pom");
        Files.write(target.resolve("a-terra.zip"), new byte[] {1});
        Files.writeString(repo.resolve("pom.xml"), "<project>edited</project>\n");  // one modified tracked file

        var run = script();

        assertThat(run.rc()).as("<<a RELEASE-<HEAD> file over bytes that are not HEAD's>> " + run.out()).isNotEqualTo(0);
        assertThat(run.out()).contains("pom.xml");
        assertThat(out).doesNotExist();
    }

    @Test
    void anUntrackedFileDoesNotBlockTheRelease() throws Exception {
        Files.write(target.resolve("a-terra.zip"), new byte[] {1});
        Files.writeString(repo.resolve("scratch.txt"), "build output, not tracked");

        assertThat(script().rc()).isEqualTo(0);
        assertThat(out.resolve("RELEASE-" + tip + ".sha256")).exists();
    }
}
