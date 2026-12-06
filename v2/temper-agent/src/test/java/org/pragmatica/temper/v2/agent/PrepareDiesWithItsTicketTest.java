package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.entry.PollReply;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V241-R1 item 4: a ticket the controller revokes or cancels while its workspace is being prepared takes its prepare with it. The preparation is cancelled (its git is cut: the thread
/// that waits on git is interrupted, which the bounded runner answers by killing the tree), and its entry is forgotten, so the same id offered again prepares afresh and never reads
/// the cancelled one's expiry.
class PrepareDiesWithItsTicketTest {
    private static final int SECONDS = 10;

    @Test
    void aRevokedTicket_hasItsPrepareCancelled_andItsIdPreparesAfresh(@TempDir Path root, @TempDir Path state, @TempDir Path quiet, @TempDir Path again) throws Exception {
        taken(root, state, quiet, again, ProductionWiringFixture.revoking(StartPathFixture.ID));
    }

    @Test
    void aCancelledTicket_hasItsPrepareCancelled_andItsIdPreparesAfresh(@TempDir Path root, @TempDir Path state, @TempDir Path quiet, @TempDir Path again) throws Exception {
        taken(root, state, quiet, again, ProductionWiringFixture.cancelling(StartPathFixture.ID));
    }

    private static void taken(Path root, Path state, Path quiet, Path again, PollReply ending) throws Exception {
        try (var path = new StartPathFixture(root).holding()) {
            var wiring = path.wiring(state);
            var first = wiring.loopSending(WiredFixture.quiet(quiet), new ArrayList<>(), List.of(ProductionWiringFixture.running(List.of(StartPathFixture.ID)), ending));

            wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
            StartPathFixture.pollsOnTime(first, SECONDS);
            assertThat(path.entered.await(SECONDS, TimeUnit.SECONDS)).as("the prepare began").isTrue();
            StartPathFixture.pollsOnTime(first, SECONDS);
            assertThat(wiring.has(StartPathFixture.ID, BookPaths.ACCEPT)).as("the ticket left the book").isFalse();
            assertThat(path.interrupted.await(SECONDS, TimeUnit.SECONDS)).as("the prepare of the ticket that left was cancelled (its git was cut)").isTrue();
            path.release();
            wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);

            var second = path.loop(wiring, again, new ArrayList<>());

            assertThat(StartPathFixture.pollsUntil(second, () -> wiring.has(StartPathFixture.ID, BookPaths.UNIT), SECONDS)).as("the same id prepares afresh and starts").isTrue();
            assertThat(path.started).as("systemd-run").hasSize(1);
        }
    }
}
