package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Unit.unit;

/// N1 (C-SSTART-SPLIT), LEVEL B: the boot refusal sits before anything is built, so a refused agent has no loop to poll. The test drives
/// the entry path that starts the real loop (`AgentMain.run`: assemble, then `LoopRunner` over the production `PollLoop`), with a sleeper
/// that counts the polls: `LoopRunner` waits once after every poll, success or failure, so the sleeper's count is the number of polls the
/// loop made. The stop signal allows one period, so the count is 0 (the loop never started) or 1. The clean mount counts one: that is the
/// control, the same driver on a mount that is not refused polls, so the refused agents' zero is a count that can be red. [guess: the
/// poll itself fails on this bare host root (no meminfo, no terms) before it would send a request, so the count is of poll attempts, not
/// of requests on the wire; a transport counter would read 0 on the clean mount too.] `main` turns the failure into exit 2 as it does
/// every refusal (`AgentMain.refuse`). The refusal is a boot one only: no protocol or `RefusalReason` change.
class AgentMainRefusesALocaleventsMountTest {
    /// The stand-in for the clock and the stop signal: counts the polls (one wait follows each) and permits one period.
    private static final class Periods {
        final AtomicInteger polls = new AtomicInteger();
        private final AtomicInteger periods = new AtomicInteger();

        Result<Unit> wait(Duration duration) {
            polls.incrementAndGet();
            return Result.success(unit());
        }

        boolean permitted() {
            return periods.getAndIncrement() == 0;
        }
    }

    private record Run(Result<Unit> outcome, int polls) {
        String message() {
            return outcome.fold(cause -> cause.message(), _ -> "STARTED");
        }
    }

    private static Map<String, String> environment(Path home) {
        return Map.of("TEMPER_AGENT_KEY", EntryFixtures.KEY_VALUE, "TEMPER_AGENT_HOST", "h", "HOME", home.toString(),
                      "TEMPER_AGENT_UID", "1001", "TEMPER_AGENT_JOB_SCRIPT", "/home/temper/.temper/agent/job.sh",
                      "TEMPER_AGENT_CONTROLLER_URL", "http://127.0.0.1:9");
    }

    private static Run runOver(Path home, String mountinfo) {
        var periods = new Periods();
        var outcome = AgentMain.run(environment(home), MountFixture.with(home, mountinfo), periods::wait, periods::permitted);

        return new Run(outcome, periods.polls.get());
    }

    @Test
    void aMountCarryingMemoryLocalevents_refusesBeforeAnyPoll(@TempDir Path home) {
        var run = runOver(home, MountFixture.LOCAL_EVENTS);

        assertThat(run.message()).contains("memory_localevents");
        assertThat(run.polls()).as("polls made by a refused agent").isZero();
    }

    @Test
    void noCgroup2Line_refusesBeforeAnyPoll(@TempDir Path home) {
        var run = runOver(home, "25 1 8:1 / / rw - ext4 /dev/sda1 rw\n");

        assertThat(run.message()).contains("memory_localevents");
        assertThat(run.polls()).as("polls made by a refused agent").isZero();
    }

    @Test
    void anUnreadableMountinfo_refusesBeforeAnyPoll(@TempDir Path home) {
        var run = runOver(home, "garbage\n");

        assertThat(run.message()).contains("memory_localevents");
        assertThat(run.polls()).as("polls made by a refused agent").isZero();
    }

    /// The control: the same entry path on a clean mount starts the loop, and the loop polls once in its one permitted period.
    @Test
    void aCleanMount_startsTheLoop_andPollsOnce(@TempDir Path home) {
        var run = runOver(home, MountFixture.CLEAN);

        assertThat(run.message()).isEqualTo("STARTED");
        assertThat(run.polls()).as("polls made by an agent on a clean mount").isEqualTo(1);
    }
}
