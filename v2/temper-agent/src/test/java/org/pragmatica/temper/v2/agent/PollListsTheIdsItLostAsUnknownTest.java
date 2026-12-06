package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// N3 (b), IB2 row "no directory, no unit, in `running[]`": an id the answer states as running that the agent has no ticket directory
/// for is listed under `unknown[]` of the next poll, The ids come from the answer, so the loop is
/// driven through the production book and the production poll source; a source that sends `List.of()` fails here by assertion.
class PollListsTheIdsItLostAsUnknownTest {
    private static final TicketId GHOST = TicketId.fromWire("g00000000009");

    @Test
    void aRunningIdWithNoDirectory_isListedUnderUnknownOnTheNextPoll(@TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var wiring = new ProductionWiringFixture(state);
        var sent = new ArrayList<PollBody>();
        var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.running(List.of(GHOST)), ProductionWiringFixture.running(List.of()));

        loop.pollOnce();
        loop.pollOnce();

        assertThat(sent).hasSize(2);
        assertThat(sent.getLast().unknown()).containsExactly(GHOST);
    }
}
