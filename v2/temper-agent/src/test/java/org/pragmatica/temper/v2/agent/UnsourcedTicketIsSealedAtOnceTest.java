package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V241-R1 item 4: a granted ticket whose `accept.json` names no source bundle or states no spec is deterministic (no retry can change the file): it is sealed at once,
/// terminal REFUSED(agent-failed), by the poll that finds it, not LOST after a run deadline it may not even state, and the cause is IN THE RECORD (`findingsAbsent`: `no run: <cause>`).
class UnsourcedTicketIsSealedAtOnceTest {
    private static final int SECONDS = 10;

    @Test
    void aTicketWithASpecAndNoSource_isSealedRefusedAtOnce_namingTheMissingSourceInTheRecord(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var loop = path.loop(wiring, quiet, new ArrayList<>());

            wiring.grantedWithDeadline(StartPathFixture.ID, ProductionWiringFixture.BASELINE, 3600);
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.DURABLE), SECONDS)).as("sealed by the poll that finds it").isTrue();
            var record = StartPathFixture.recordOf(wiring);

            assertThat(StartPathFixture.verdictOf(record)).isEqualTo("REFUSED(agent-failed)");
            assertThat(record.findingsAbsent().map(absent -> absent.reason()).or("")).as("the cause is in the record").startsWith("no run: ").contains("names no source bundle");
            assertThat(path.started).as("no unit").isEmpty();
        }
    }

    @Test
    void aTicketWithNoSpec_isSealedRefusedAtOnce_namingTheMissingSpecInTheRecord(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var loop = path.loop(wiring, quiet, new ArrayList<>());

            wiring.granted(StartPathFixture.ID, ProductionWiringFixture.BASELINE);
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.DURABLE), SECONDS)).as("sealed by the poll that finds it").isTrue();
            var record = StartPathFixture.recordOf(wiring);

            assertThat(StartPathFixture.verdictOf(record)).isEqualTo("REFUSED(agent-failed)");
            assertThat(record.findingsAbsent().map(absent -> absent.reason()).or("")).as("the cause is in the record").startsWith("no run: ").contains("states no spec");
            assertThat(path.started).as("no unit").isEmpty();
        }
    }
}
