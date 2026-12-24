package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.poll.PollBody;

import static org.assertj.core.api.Assertions.assertThat;

/// #379: a job whose bootstrap pre-step failed (`job.sh` exit 8) never started the main run, so `runs/1/mvn.log` does not exist and the pre-step's log (`<out>/bootstrap.log`) is the only log the ticket has: the sealed archive's
/// log member carries it, and `temper log` therefore shows why the bootstrap failed. A pre-step that passed (`bootstrap-exit` 0) has its log there too, before the main run's
/// (temper#596): a job that hung after it was sealed with no log at all.
class BootstrapLogInTheArchiveTest {
    private static final String FAILURE = "[ERROR] Failed to execute goal on project jbct-maven-plugin: boom\n";

    private static String sealedLog(Path root, Path state, Path hostRoot, String shown, String bootstrapExit, boolean mainRun) throws IOException {
        var host = SealFixture.of(root, shown);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), AgentSeams.production().findings());
        var sent = new ArrayList<PollBody>();

        wiring.started(StartPathFixture.ID, host.windows().baseline().unwrap());
        var out = wiring.state().resolve("out").resolve(StartPathFixture.ID.value());

        ReportFixture.text(out.resolve("marker"), Instant.now().minus(Duration.ofMinutes(1)).getEpochSecond() + "000000000\n");
        ReportFixture.text(out.resolve("bootstrap-exit"), bootstrapExit);
        ReportFixture.text(out.resolve("bootstrap.log"), FAILURE);
        if (mainRun) {
            ReportFixture.text(out.resolve("runs").resolve("1").resolve("exit"), "0\n");
            ReportFixture.text(out.resolve("runs").resolve("1").resolve("mvn.log"), "MAIN RUN LOG\n");
        }
        var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.running(List.of(StartPathFixture.ID)), ProductionWiringFixture.running(List.of(StartPathFixture.ID)));

        loop.pollOnce().unwrap();
        var archive = Files.readAllBytes(wiring.ticket(StartPathFixture.ID).resolve(UploadPaths.ARCHIVE));

        return new String(ArchiveSealTest.Tar.members(archive).get("log"), StandardCharsets.UTF_8);
    }

    @Test
    void aFailedBootstrapsLogIsTheArchivesLog(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var log = sealedLog(root, state, hostRoot, UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 8), "1\n", false);

        assertThat(log).isEqualTo(FAILURE);
    }

    @Test
    void aPassedBootstrapsLogComesBeforeTheMainRuns(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var log = sealedLog(root, state, hostRoot, UnitShowFixture.ended("success", "exited", 0), "0\n", true);

        assertThat(log).isEqualTo(FAILURE + "MAIN RUN LOG\n");
    }
}
