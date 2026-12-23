package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.agent.entry.PollTransport;
import org.pragmatica.temper.v2.protocol.poll.PollBody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Unit.unit;

/// N1 (C-SSTART-SPLIT), LEVEL B: the boot refusal sits before anything is built, so a refused agent has no loop to poll. The test drives
/// the entry path that starts the real loop (`AgentMain.run`: the real assemble and mount check, then `LoopRunner` over the built
/// `PollLoop`), with the loop's snapshot source and transport swapped (`adjust`) for fakes: the source answers a body, the transport
/// counts the sends it is handed and fails them (no answer to apply). The stop signal allows one period, so the count of sends is 0 (the
/// loop never started) or 1. The clean mount counts one: that is the control, the same driver on a mount that is not refused sends, so the
/// refused agents' zero is a count that can be red. `main` turns the failure into exit 2 as it does every refusal (`AgentMain.refuse`).
/// The refusal is a boot one only: no protocol or `RefusalReason` change.
class AgentMainRefusesALocaleventsMountTest {
    /// The clock and the stop signal: no wait, one period.
    private static final class Periods {
        private final AtomicInteger periods = new AtomicInteger();

        Result<Unit> wait(Duration duration) {
            return Result.success(unit());
        }

        boolean permitted() {
            return periods.getAndIncrement() == 0;
        }
    }

    /// The transport that counts the polls sent to it.
    private static final class CountingTransport implements PollTransport {
        final AtomicInteger sends = new AtomicInteger();

        @Override
        public Result<PollReply> exchange(PollBody body) {
            sends.incrementAndGet();
            return Causes.cause("controller down").result();
        }
    }

    private record Run(Result<Unit> outcome, int sends) {
        String message() {
            return outcome.fold(cause -> cause.message(), _ -> "STARTED");
        }
    }

    private static Map<String, String> environment(Path home) {
        return Map.of("TEMPER_AGENT_KEY", EntryFixtures.KEY_VALUE, "TEMPER_AGENT_HOST", "h", "HOME", home.toString(),
                      "TEMPER_AGENT_UID", "1001", "TEMPER_AGENT_GIT_MAX", "536870912", "TEMPER_AGENT_JOB_SCRIPT", "/home/temper/.temper/agent/job.sh",
                      "TEMPER_AGENT_CONTROLLER_URL", "http://127.0.0.1:9");
    }

    private static Run runOver(Path home, String mountinfo) {
        var periods = new Periods();
        var transport = new CountingTransport();
        var outcome = AgentMain.run(environment(home),
                                    MountFixture.with(home, mountinfo),
                                    periods::wait,
                                    periods::permitted,
                                    built -> PollLoop.pollLoop(epoch -> Result.success(EntryFixtures.poll(epoch)),
                                                           transport, built.book(), built.extras(), built.epochs(), built.hooks()));

        return new Run(outcome, transport.sends.get());
    }

    @Test
    void aMountCarryingMemoryLocalevents_refusesBeforeAnyPoll(@TempDir Path home) {
        var run = runOver(home, MountFixture.LOCAL_EVENTS);

        assertThat(run.message()).contains("memory_localevents");
        assertThat(run.sends()).as("sends by a refused agent").isZero();
    }

    @Test
    void noCgroup2Line_refusesBeforeAnyPoll(@TempDir Path home) {
        var run = runOver(home, "25 1 8:1 / / rw - ext4 /dev/sda1 rw\n");

        assertThat(run.message()).contains("memory_localevents");
        assertThat(run.sends()).as("sends by a refused agent").isZero();
    }

    @Test
    void anUnreadableMountinfo_refusesBeforeAnyPoll(@TempDir Path home) {
        var run = runOver(home, "garbage\n");

        assertThat(run.message()).contains("memory_localevents");
        assertThat(run.sends()).as("sends by a refused agent").isZero();
    }

    /// The control: the same entry path on a clean mount starts the loop, and the loop sends one poll in its one permitted period.
    @Test
    void aCleanMount_startsTheLoop_andSendsOnePoll(@TempDir Path home) {
        var run = runOver(home, MountFixture.CLEAN);

        assertThat(run.message()).isEqualTo("STARTED");
        assertThat(run.sends()).as("sends by an agent on a clean mount").isEqualTo(1);
    }
}
