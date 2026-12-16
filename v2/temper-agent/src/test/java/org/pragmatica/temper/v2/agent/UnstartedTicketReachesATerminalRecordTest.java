package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.window.WindowSample;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;

/// C-POLL-ISOLATE-A condition: a ticket whose start fails on every poll still reaches a terminal record. Its grant is older than the run deadline
/// of its spec, its `systemd-run` cannot be started, and no unit was ever recorded (`unit.json` absent); the poll seals it LOST naming
/// `start-failed`, and a ticket whose deadline has not passed is left alone (the start is tried again). Nothing else moves a never-started
/// RUNNING ticket to a terminal state: the controller's moves are the agent's `unknown[]`, a host retirement and the record upload.
class UnstartedTicketReachesATerminalRecordTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    private static ProductionWiringFixture failingStart(SealFixture host, Path state) {
        return new ProductionWiringFixture(state,
                                           argv -> String.join(" ", argv).contains("systemd-run")
                                                   ? HostError.NotRun.notRun("systemd-run", "cannot start").<CommandOutput> result()
                                                   : host.runner().run(argv),
                                           host.root());
    }

    private static WindowSample grantedAt(WindowSample baseline, Instant at) {
        return WindowSample.windowSample(UtcInstant.utcInstant(at).unwrap(), baseline.vmstat(), baseline.roots(), baseline.queueOomLocal(), baseline.docker(), baseline.beside());
    }

    @Test
    void aStartThatFailsEveryPoll_isSealedLostStartFailed_oncePastTheRunDeadline(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, ENDED);
        var wiring = failingStart(host, state);
        var id = SealFixture.TICKET;

        wiring.grantedWithDeadline(id, grantedAt(host.windows().baseline().unwrap(), Instant.now().minusSeconds(3600)), 60);
        var polled = wiring.loopReplying(ProductionWiringFixture.running(List.of(id))).pollOnce();

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(wiring.has(id, BookPaths.SEALED)).as("record.json").isTrue();
        assertThat(Files.readString(wiring.ticket(id).resolve(BookPaths.SEALED))).as("the record").contains("start-failed");
    }

    @Test
    void aStartThatFailsButIsNotYetPastItsRunDeadline_isLeftAlone(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, ENDED);
        var wiring = failingStart(host, state);
        var id = SealFixture.TICKET;

        wiring.grantedWithDeadline(id, grantedAt(host.windows().baseline().unwrap(), Instant.now()), 3600);
        wiring.loopReplying(ProductionWiringFixture.running(List.of(id))).pollOnce();

        assertThat(wiring.has(id, BookPaths.SEALED)).as("record.json").isFalse();
    }
}
