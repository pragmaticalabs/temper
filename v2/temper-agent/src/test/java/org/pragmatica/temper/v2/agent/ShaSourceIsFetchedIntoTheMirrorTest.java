package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S4H-WIRING item 4, through the production wiring (`AgentMain`, `JobSources`): an accept that states a spec and names no source bundle is a SHA source. The agent fetches
/// the commit the spec names into the host's mirror (no blob is asked of the controller), adds the worktree at it, and starts the unit in it. A fetch that fails is
/// transient: the ticket seals `LOST(start-failed)`, which can be run again, never a terminal refusal.
class ShaSourceIsFetchedIntoTheMirrorTest {
    private static final int SECONDS = 10;

    @Test
    void aSpecWithNoBundle_isFetchedIntoTheMirror_andItsUnitStartsInTheWorkspace(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root).withoutTheCommit()) {
            var wiring = path.wiring(state);
            var loop = path.loop(wiring, quiet, new ArrayList<>());

            wiring.grantedWithDeadline(StartPathFixture.ID, ProductionWiringFixture.BASELINE, 3600);
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.UNIT), SECONDS)).as("the unit starts once the sha is in the mirror").isTrue();
            assertThat(path.started).as("systemd-run").hasSize(1);
            assertThat(path.started.getFirst()).as("in the prepared workspace").contains("WorkingDirectory=/state/ws/" + StartPathFixture.ID.value());
            assertThat(path.git).as("the sha is fetched by name into the mirror").anyMatch(call -> call.startsWith("fetch") && call.contains(" origin " + StartPathFixture.HEAD));
            assertThat(path.git).as("the worktree is added at the sha").anyMatch(call -> call.startsWith("worktree add --detach") && call.endsWith(StartPathFixture.HEAD));
            assertThat(path.git).as("no bundle is read: there is none").noneMatch(call -> call.startsWith("bundle"));
        }
    }

    @Test
    void aFetchThatFails_isTransient_sealedLostStartFailed_withNoUnit(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root).withoutTheCommit().failing("fetch", Causes.cause("deadline exceeded"))) {
            var wiring = path.wiring(state);
            var loop = path.loop(wiring, quiet, new ArrayList<>());

            wiring.grantedWithDeadline(StartPathFixture.ID, ProductionWiringFixture.BASELINE, 3600);
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.DURABLE), SECONDS)).as("sealed by a later poll").isTrue();
            var record = StartPathFixture.recordOf(wiring);

            assertThat(StartPathFixture.verdictOf(record)).as("a failed fetch is the host's, so it can be run again").isEqualTo("LOST(start-failed)");
            assertThat(record.findingsAbsent().map(absent -> absent.reason()).or("")).as("the cause is in the record").startsWith("no run: ").contains("fetch");
            assertThat(path.started).as("no unit").isEmpty();
        }
    }
}
