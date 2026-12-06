package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// A job that was revoked leaves the book (IB1 step 4): its `grant.json` is gone, so it has no window baseline to seal against, and its
/// `unit.json` stays. The sweep does not read it: the poll after the revoke succeeds, writes no record and raises no alarm (a sweep that read it
/// would fail the seal on "No grant.json" on every poll, forever). NEW with C-V234-R1 item 1, found while isolating the sweep: not red-first.
class RevokedStartedTicketIsNotSealedTest {
    @Test
    void aStartedTicketThatWasRevoked_isNeitherSealedNorAlarmedOn(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());
        var id = SealFixture.TICKET;

        wiring.started(id, host.windows().baseline().unwrap());
        var loop = wiring.loopReplying(ProductionWiringFixture.revoking(id), ProductionWiringFixture.running(List.of()));

        assertThat(loop.pollOnce().isSuccess()).as("the revoking poll").isTrue();
        assertThat(wiring.has(id, BookPaths.GRANT)).as("grant.json after the revoke").isFalse();
        assertThat(loop.pollOnce().isSuccess()).as("the poll after the revoke").isTrue();
        assertThat(wiring.has(id, BookPaths.SEALED)).as("record.json").isFalse();
        assertThat(wiring.alarms).as("the alarms").isEmpty();
    }
}
