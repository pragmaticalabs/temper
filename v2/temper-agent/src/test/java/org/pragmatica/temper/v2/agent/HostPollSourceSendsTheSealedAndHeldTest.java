package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.RecordDigest;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.WiredFixture.PLENTY;

/// N3 (b), C-SSTART-SPLIT: `sealed[]` is `SealedHashes`' list (a durable record, listed with the sha-256 of the file's bytes), and
/// `held[]` lists the tickets the agent holds under a grant; each list is non-empty when the book says it should be. A source that
/// sends `List.of()` for either fails here by assertion. `unknown[]` is pinned at the loop (`PollListsTheIdsItLostAsUnknownTest`).
class HostPollSourceSendsTheSealedAndHeldTest {
    private static final String RECORD = "{\"id\":\"s00000000001\"}";

    private static String hash() {
        return RecordDigest.sha256(RECORD.getBytes(StandardCharsets.UTF_8)).unwrap();
    }

    @Test
    void aDurableRecord_isListedUnderSealedWithTheHashOfItsBytes(@TempDir Path root) {
        var tickets = FakeTickets.empty().file("s00000000001", BookPaths.SEALED, RECORD).file("s00000000001", BookPaths.DURABLE, "");

        var body = WiredFixture.source(WiredFixture.quiet(root), tickets, PLENTY, Refusals.refusals(_ -> {}), new java.util.ArrayList<>()).snapshot(9).unwrap();

        assertThat(body.sealed()).containsExactly(Sealed.sealed(TicketId.fromWire("s00000000001"), hash()));
    }

    @Test
    void aTicketHeldUnderAGrant_isListedUnderHeld_andAnAcceptOnlyOneIsNot(@TempDir Path root) {
        var tickets = FakeTickets.empty().accepted("g00000000001", 5, 2 * GIB).granted("g00000000001", 2 * GIB)
                              .accepted("a00000000001", 6, GIB);

        var body = WiredFixture.source(WiredFixture.quiet(root), tickets, PLENTY, Refusals.refusals(_ -> {}), new java.util.ArrayList<>()).snapshot(9).unwrap();

        assertThat(body.held()).containsExactly(TicketId.fromWire("g00000000001"));
        assertThat(body.accepted()).hasSize(2);
    }
}
