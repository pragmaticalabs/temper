package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.EntryFixtures.ID;
import static org.pragmatica.temper.v2.agent.ProductionWiringFixture.cancelling;
import static org.pragmatica.temper.v2.agent.ProductionWiringFixture.retired;
import static org.pragmatica.temper.v2.agent.ProductionWiringFixture.revoking;

/// WP9 F1 (C-WP9-UNWIRED), the WP8 hand-off: `main` wires a unit stop that FAILS ("pending WP8 identity-checked stop") until
/// WP8's stop, which checks the unit's identity before it stops anything, replaces it. A stop that cannot be done is a failed poll
/// with the files untouched, never a job dropped with its unit still running.
class ProductionUnitStopFailsUntilWp8Test {
    private static final String PENDING = "pending WP8 identity-checked stop";

    @Test
    void revokingARunningJob_failsNamingTheStop_andLeavesTheJobAsItWas(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);

        var polled = host.productionLoopReplying(revoking(ID)).pollOnce();

        assertThat(polled.isFailure()).as("the poll").isTrue();
        polled.onSuccess(done -> {}).onFailure(cause -> assertThat(cause.message()).contains(PENDING));
        assertThat(host.has(ID, BookPaths.GRANT)).as("grant.json").isTrue();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isTrue();
    }

    @Test
    void cancellingARunningJob_failsNamingTheStop(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);

        var polled = host.productionLoopReplying(cancelling(ID)).pollOnce();

        assertThat(polled.isFailure()).as("the poll").isTrue();
        assertThat(host.has(ID, BookPaths.GRANT)).as("grant.json").isTrue();
    }

    @Test
    void aRetirementWithARunningJob_failsNamingTheStop(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);

        var polled = host.productionLoopReplying(retired()).pollOnce();

        assertThat(polled.isFailure()).as("the poll, so the 410 comes again").isTrue();
        polled.onSuccess(done -> {}).onFailure(cause -> assertThat(cause.message()).contains(PENDING));
    }

    @Test
    void revokingAnAcceptedJob_needsNoStop_soItSucceeds(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.accepted(ID);

        var polled = host.productionLoopReplying(revoking(ID)).pollOnce();

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isFalse();
    }
}
