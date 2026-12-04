package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.EntryFixtures.ID;
import static org.pragmatica.temper.v2.agent.ProductionWiringFixture.revoking;

/// WP9 F2 (C-V208): `revoked[]` of a job that runs (it has `grant.json`) stops its unit and drops the grant as well as the accept,
/// through the production wiring. The unit goes first: a failed stop leaves both files, so the next answer states the revoke
/// again and nothing is left that looks like a job without a unit.
class RevokingARunningJobStopsItsUnitTest {
    @Test
    void aRevokedRunningJob_hasItsUnitStopped_andItsGrantAndAcceptDropped(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);

        var polled = host.loopReplying(revoking(ID)).pollOnce();

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(host.runner.stopped()).as("the units stopped").hasSize(1).allSatisfy(call -> assertThat(call).contains("temper-job-" + ID.value()));
        assertThat(host.has(ID, BookPaths.GRANT)).as("grant.json").isFalse();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isFalse();
    }

    @Test
    void aUnitThatWillNotStop_leavesTheJobAsItWas_andFailsThePoll(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);
        host.runner.exit = 1;
        host.runner.output = "Failed to stop temper-job-t1.service: Access denied";

        var polled = host.loopReplying(revoking(ID)).pollOnce();

        assertThat(polled.isFailure()).as("the poll, so the revoke comes again").isTrue();
        assertThat(host.has(ID, BookPaths.GRANT)).as("grant.json").isTrue();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isTrue();
    }

    @Test
    void aUnitThatIsNotLoaded_isAlreadyStopped(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);
        host.runner.exit = 5;
        host.runner.output = "Failed to stop temper-job-t1.service: Unit temper-job-t1.service not loaded.";

        var polled = host.loopReplying(revoking(ID)).pollOnce();

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(host.has(ID, BookPaths.GRANT)).as("grant.json").isFalse();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isFalse();
    }
}
