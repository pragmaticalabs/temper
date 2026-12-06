package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V241-R1 item 2: a git call that could not RUN to an answer (its deadline, an IO error) says nothing about the source: the ticket is LOST(start-failed), which the
/// controller can run again, never the terminal REFUSED(agent-failed) a parsed git answer (a damaged bundle, a wrong tree) earns. Classified by the failure's CAUSE
/// (the runner's failure channel), never by its text: the two causes below share no word. One test per transient input, at every git call whose failure was terminal
/// before (the bundle's verify, the read-back of the head, the clean check of the tree).
class GitFailureIsTransientTest {
    private static final int SECONDS = 10;
    private static final List<String> STEPS = List.of("bundle verify", "rev-parse", "status");

    @Test
    void aGitTimeout_atEveryStep_isLostStartFailed(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        sealedLostBy(root, state, quiet, Causes.cause("git ran past its deadline of PT5M and was killed"));
    }

    @Test
    void anIoErrorOfGit_atEveryStep_isLostStartFailed(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        sealedLostBy(root, state, quiet, Causes.fromThrowable(new IOException("Stale file handle")));
    }

    private static void sealedLostBy(Path root, Path state, Path quiet, Cause cause) throws Exception {
        for (var step : STEPS) {
            try (var path = new StartPathFixture(Files.createTempDirectory(root, "h")).failing(step, cause)) {
                var wiring = path.wiring(Files.createTempDirectory(state, "s"));
                var loop = path.loop(wiring, Files.createTempDirectory(quiet, "q"), new ArrayList<>());

                wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
                assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.DURABLE), SECONDS)).as("sealed after the failure of " + step).isTrue();
                assertThat(StartPathFixture.verdictOf(StartPathFixture.recordOf(wiring))).as("a git call that could not run (" + step + ") is transient: LOST, run again").isEqualTo("LOST(start-failed)");
            }
        }
    }
}
