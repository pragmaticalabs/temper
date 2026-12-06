package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// C-SSTART-B2-SOURCE item 3: a bundle whose base the host's mirror lacks makes the start fetch the mirror ONCE and verify again, within the prepare's deadline: a base
/// the fetch brought lets the unit start, a second miss seals the ticket `LOST(start-failed)` (a mirror that is behind is the host's, so the ticket can be run again).
/// Through the production start path, git a script.
class BaseMissingIsFetchedOnceAtStartTest {
    private static final int SECONDS = 10;

    @Test
    void aMissingBase_isFetchedOnce_andTheVerificationRetried_thenTheUnitStarts(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root).lackingBase(1)) {
            var wiring = path.wiring(state);
            var loop = path.loop(wiring, quiet, new ArrayList<>());

            wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.UNIT), SECONDS)).as("the unit starts").isTrue();
            assertThat(path.mirrorFetches()).as("the mirror is fetched once").isEqualTo(1);
            assertThat(path.calls("bundle verify")).as("the bundle is verified, then once more").isEqualTo(2);
            assertThat(wiring.alarms).as("alarms").isEmpty();
        }
    }

    @Test
    void aBaseThatIsStillMissingAfterTheFetch_isSealedLostStartFailed_withoutAThirdTry(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root).lackingBase(100)) {
            var wiring = path.wiring(state);
            var loop = path.loop(wiring, quiet, new ArrayList<>());

            wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.DURABLE), SECONDS)).as("the ticket is sealed").isTrue();
            assertThat(StartPathFixture.verdictOf(StartPathFixture.recordOf(wiring))).as("the verdict").isEqualTo("LOST(start-failed)");
            assertThat(path.mirrorFetches()).as("the mirror is fetched once").isEqualTo(1);
            assertThat(path.calls("bundle verify")).as("verified twice, never a third time").isEqualTo(2);
            assertThat(path.started).as("no unit").isEmpty();
        }
    }
}
