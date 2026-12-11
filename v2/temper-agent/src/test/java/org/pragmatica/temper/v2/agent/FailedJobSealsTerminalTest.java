package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #329: a failed job's unit stays loaded as `failed` but its cgroup is gone, so the end read of the window fails; the seal then failed on every poll
/// and the ticket stayed RUNNING. A job that ended with a non-zero exit reaches a terminal FAILED record carrying its exit status whether or not its
/// counters can be read (`unreadable` window, never a made-up zero), and a cancel reaches a terminal record too. Each is bounded in polls.
class FailedJobSealsTerminalTest {
    private static final String FAILED_RC5 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 5);
    private static final String EXITED_0 = UnitShowFixture.ended("success", "exited", 0);
    private static final String STOPPED = UnitShowFixture.shown("inactive", "dead", "signal", "killed", 15);
    private static final TicketId ID = SealFixture.TICKET;
    private static final int POLLS = 3;

    private static TicketRecord recordOf(SealFixture fixture) {
        return BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    private static TicketRecord recordOf(ProductionWiringFixture wiring) throws IOException {
        return BookStores.MAPPER.readString(Files.readString(wiring.ticket(ID).resolve(BookPaths.SEALED)), TicketRecord.class).unwrap();
    }

    @Test
    void aJobThatExitedNonZero_sealsFailedWithItsExitStatus_whileItsCgroupIsGone(@TempDir Path root) {
        var fixture = SealFixture.of(root, FAILED_RC5).ownGone();

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(sealed.isSuccess()).as("seal result: " + sealed).isTrue();
        var record = recordOf(fixture);
        assertThat(record.exit()).as("exit").isEqualTo(Exit.Exited.exited(5));
        assertThat(record.window()).as("the window is unreadable, not none").isEqualTo(WindowKills.UNREADABLE);
        assertThat(VerdictRules.verdict(record).unwrap()).as("verdict").isInstanceOf(Verdict.Failed.class);
    }

    @Test
    void aJobWhoseCgroupIsGone_reachesATerminalRecordWithinThePolls_andIsReleased(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, FAILED_RC5).ownGone();
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());

        wiring.started(ID, host.windows().baseline().unwrap());
        var loop = wiring.loopReplying(ProductionWiringFixture.running(List.of(ID)));
        for (int poll = 0; poll < POLLS && !wiring.has(ID, BookPaths.DURABLE); poll++) {
            loop.pollOnce();
        }

        assertThat(wiring.has(ID, BookPaths.DURABLE)).as("record.durable within " + POLLS + " polls").isTrue();
        assertThat(wiring.alarms).as("no seal-failed alarm left standing").isEmpty();
        assertThat(wiring.stop.stopped).as("the unit is released after its record").containsExactly(ID);
        assertThat(recordOf(wiring).exit()).isEqualTo(Exit.Exited.exited(5));
    }

    @Test
    void aCancelWhileTheSealKeepsFailing_reachesACancelledRecordWithinThePolls(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, EXITED_0).ownGone();
        var stopped = new AtomicBoolean();
        var wiring = new ProductionWiringFixture(state,
                                                 argv -> argv.contains("temper-job-" + ID.value())
                                                         ? Result.success(CommandOutput.commandOutput(0, stopped.get() ? STOPPED : EXITED_0))
                                                         : host.runner().run(argv),
                                                 host.root());

        wiring.started(ID, host.windows().baseline().unwrap());
        var running = wiring.loopReplying(ProductionWiringFixture.running(List.of(ID)));

        running.pollOnce();
        assertThat(wiring.has(ID, BookPaths.SEALED)).as("a clean exit with an unreadable cgroup keeps failing, it is not sealed").isFalse();
        assertThat(wiring.alarms).as("seal-failed is alarmed").isNotEmpty();
        wiring.loopReplying(ProductionWiringFixture.cancelling(ID)).pollOnce();
        stopped.set(true);
        for (int poll = 0; poll < POLLS && !wiring.has(ID, BookPaths.DURABLE); poll++) {
            running.pollOnce();
        }

        assertThat(wiring.has(ID, BookPaths.DURABLE)).as("record.durable within " + POLLS + " polls of the cancel").isTrue();
        assertThat(VerdictRules.verdict(recordOf(wiring)).unwrap()).as("verdict").isEqualTo(Verdict.Cancelled.cancelled());
    }
}
