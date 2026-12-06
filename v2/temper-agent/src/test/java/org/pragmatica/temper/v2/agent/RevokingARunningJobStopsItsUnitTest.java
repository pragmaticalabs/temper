package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.utils.Causes;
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
        assertThat(host.stop.stopped).as("the units stopped").containsExactly(ID);
        assertThat(host.has(ID, BookPaths.GRANT)).as("grant.json").isFalse();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isFalse();
    }

    @Test
    void aUnitThatWillNotStop_leavesTheJobAsItWas_andRaisesTheTicketsAlarm(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);
        host.stop.answer = Causes.cause("Failed to stop temper-job-t1.service: Access denied").result();

        var polled = host.loopReplying(revoking(ID)).pollOnce();

        assertThat(polled.isSuccess()).as("the poll goes on (C-POLL-ISOLATE)").isTrue();
        assertThat(host.alarms.stream().filter(alarm -> alarm.step().equals("revoke")).map(alarm -> alarm.ticket()).toList()).as("the ticket named").containsExactly(Option.some(ID));
        assertThat(host.has(ID, BookPaths.GRANT)).as("grant.json").isTrue();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isTrue();
    }
}
