package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// N3 (a), C-SSTART-SPLIT: one `PollLoop` step per poll, after accept/start, reads each started ticket's unit status and seals an ended
/// unit: `record.json` and the durable marker are on the disk, the unit is released (design AD5 "Seal, then release", IB2 "stop and
/// `reset-failed` the unit after the seal"), and the next poll seals nothing again (a sealed ticket is done, never an error). The loop is
/// driven through the production book over a host whose unit has ended. A loop with no seal step fails here by assertion.
class PollSealsAnEndedUnitOnceTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    @Test
    void anEndedUnit_isSealedOnTheNextPollAfterItsStart_andNeverTwice(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, ENDED);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());
        var id = SealFixture.TICKET;

        wiring.started(id, host.windows().baseline().unwrap());
        var loop = wiring.loopReplying(ProductionWiringFixture.running(java.util.List.of(id)), ProductionWiringFixture.running(java.util.List.of(id)));

        loop.pollOnce().unwrap();

        assertThat(wiring.has(id, BookPaths.SEALED)).isTrue();
        assertThat(wiring.has(id, BookPaths.DURABLE)).isTrue();
        assertThat(wiring.stop.stopped).as("the seal's stop for the copy (C-398), then the release").containsExactly(id, id);

        var first = Files.readAllBytes(wiring.ticket(id).resolve(BookPaths.SEALED));

        assertThat(loop.pollOnce().isSuccess()).isTrue();
        assertThat(Files.readAllBytes(wiring.ticket(id).resolve(BookPaths.SEALED))).isEqualTo(first);
    }
}
