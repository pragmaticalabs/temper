package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.EntryFixtures.ID;
import static org.pragmatica.temper.v2.agent.EntryFixtures.OTHER;
import static org.pragmatica.temper.v2.agent.ProductionWiringFixture.cancelling;
import static org.pragmatica.temper.v2.agent.ProductionWiringFixture.stating;

/// WP9 F1 (C-WP9-UNWIRED): `cancels[]` is a revoke by another name: a `temper cancel` is stated in the answer to the poll that
/// reported the job, and the production wiring stops the unit of a running one and drops its grant and accept, as `revoked[]` does.
/// The statement is never dropped quietly: it is carried out, or the poll fails and the controller states it again.
class CancelsRevokeTheJobTest {
    @Test
    void aCancelOfARunningJob_stopsItsUnit_andDropsItsGrantAndAccept(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);
        host.running(OTHER);

        var polled = host.loopReplying(cancelling(ID)).pollOnce();

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(host.stop.stopped).as("the units stopped").containsExactly(ID);
        assertThat(host.has(ID, BookPaths.GRANT)).as("grant.json").isFalse();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isFalse();
        assertThat(host.has(OTHER, BookPaths.GRANT)).as("the other job's grant.json").isTrue();
        assertThat(host.has(OTHER, BookPaths.ACCEPT)).as("the other job's accept.json").isTrue();
    }

    /// #329: a job whose unit was started is stopped and KEPT, so the sweep seals it; dropping it left a ticket nothing sealed (the controller held it RUNNING).
    @Test
    void aCancelOfAStartedJob_stopsItsUnit_andKeepsItsGrantAndAcceptForTheSeal(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.started(ID, ProductionWiringFixture.BASELINE);

        var polled = host.loopReplying(cancelling(ID)).pollOnce();

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(host.stop.stopped).as("the unit stopped").containsExactly(ID);
        assertThat(host.has(ID, BookPaths.CANCEL)).as("cancel.json").isTrue();
        assertThat(host.has(ID, BookPaths.GRANT)).as("grant.json").isTrue();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isTrue();
    }

    @Test
    void aCancelOfAnAcceptedJob_dropsItsAccept_andStopsNothing(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.accepted(ID);

        var polled = host.loopReplying(cancelling(ID)).pollOnce();

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(host.stop.stopped).as("an accepted job has no unit to stop").isEmpty();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isFalse();
    }

    @Test
    void aUnitThatWillNotStop_leavesTheJobAsItWas_andRaisesTheTicketsAlarm(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);
        host.stop.answer = Causes.cause("Failed to stop temper-job-t1.service: Access denied").result();

        var polled = host.loopReplying(cancelling(ID)).pollOnce();

        assertThat(polled.isSuccess()).as("the poll goes on (C-POLL-ISOLATE)").isTrue();
        assertThat(host.alarms.stream().map(alarm -> alarm.ticket()).toList()).as("the ticket named").containsExactly(Option.some(ID));
        assertThat(host.has(ID, BookPaths.GRANT)).as("grant.json").isTrue();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isTrue();
    }

    /// `HostExtras` documents the order: the cancels go first, so a stand-in's failure does not hold back a revoke that is due. The
    /// poll still fails (the alarm is stated again), but the cancelled job is gone.
    @Test
    void aCancelStatedWithAnAlarm_isCarriedOutFirst_andThePollStillFailsOnTheAlarm(@TempDir Path dir) throws IOException {
        var host = new ProductionWiringFixture(dir);
        host.running(ID);

        var polled = host.loopReplying(stating(List.of(ID), List.of(), Option.none(), Option.none(), List.of("disk"))).pollOnce();

        assertThat(polled.isFailure()).as("the poll, so the alarm is stated again").isTrue();
        assertThat(host.stop.stopped).as("the cancelled unit stopped despite the stand-in's failure").containsExactly(ID);
        assertThat(host.has(ID, BookPaths.GRANT)).as("grant.json").isFalse();
        assertThat(host.has(ID, BookPaths.ACCEPT)).as("accept.json").isFalse();
    }
}
