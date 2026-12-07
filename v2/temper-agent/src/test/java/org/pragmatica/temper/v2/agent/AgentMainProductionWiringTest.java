package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.EntryFixtures.ID;
import static org.pragmatica.temper.v2.agent.EntryFixtures.OTHER;
import static org.pragmatica.temper.v2.agent.ProductionWiringFixture.adopting;
import static org.pragmatica.temper.v2.agent.ProductionWiringFixture.retired;
import static org.pragmatica.temper.v2.agent.ProductionWiringFixture.revoking;

/// WP9 F1 (C-V208): what an answer does to the host through the book `AgentMain` builds. `revoked[]` deletes the `accept.json`
/// (a revoked job is not re-adopted) and a `410` stops the units the agent started. The two components were proved apart behind
/// test-local bridges (`RevokedJobIsNotReadoptedTest`, `RetiredHostStopsItsUnitsTest`); this is the wiring between them.
class AgentMainProductionWiringTest {
    @Test
    void anAnswerRevokingAJob_deletesItsAcceptJson_andOnlyIts(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.accepted(ID);
        host.accepted(OTHER);

        var polled = host.loopReplying(revoking(ID)).pollOnce();

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("the revoked job's accept.json").isFalse();
        assertThat(host.has(OTHER, BookPaths.ACCEPT)).as("the other job's accept.json").isTrue();
        assertThat(host.stop.stopped).as("an accepted job has no unit to stop").isEmpty();
    }

    @Test
    void anAnswer410_stopsTheRunningUnits_andNotTheAcceptedOnly(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);
        host.accepted(OTHER);

        var polled = host.loopReplying(retired()).pollOnce();

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(host.stop.stopped).as("the units stopped").containsExactly(ID);
    }

    /// C-V219 N2: one rule for both inputs. A `410` deletes every `accept.json` of the book as `revoked[]` does, so the epoch the next
    /// answer adopts finds nothing to discard (`discardOlderThan` succeeds only on an empty book).
    @Test
    void anAnswer410WithABook_leavesNoAcceptJson_andTheNextAdoptionDoesNotStall(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);
        host.accepted(OTHER);
        var loop = host.loopReplying(retired(), adopting(6));

        assertThat(loop.pollOnce().isSuccess()).as("the 410 poll").isTrue();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("the running job's accept.json").isFalse();
        assertThat(host.has(OTHER, BookPaths.ACCEPT)).as("the accepted job's accept.json").isFalse();
        assertThat(host.stop.stopped).as("the units stopped").containsExactly(ID);
        assertThat(loop.pollOnce().isSuccess()).as("the poll that adopts the next epoch").isTrue();
    }

    @Test
    void aUnitThatWillNotStop_failsTheRetirement(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);
        host.stop.answer = Causes.cause("Failed to stop temper-job-t1.service: Access denied").result();

        assertThat(host.loopReplying(retired()).pollOnce().isFailure()).as("the poll, so the 410 comes again").isTrue();
    }
}
