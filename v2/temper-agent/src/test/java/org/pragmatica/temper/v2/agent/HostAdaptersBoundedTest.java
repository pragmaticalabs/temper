package org.pragmatica.temper.v2.agent;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.pragmatica.temper.v2.agent.UnitFixture.messageOf;

/// The production runner with a deadline (every `systemctl` and `docker` call has one): a command past it is a failure and its
/// whole process tree is gone; a command inside it is the plain runner's answer. The deadline is the test's own guard too.
class HostAdaptersBoundedTest {
    private static final Duration LIMIT = Duration.ofMillis(500);
    private static final Duration GUARD = Duration.ofSeconds(15);

    private static boolean alive(String marker) {
        return ProcessHandle.allProcesses()
                            .anyMatch(handle -> handle.info().commandLine().map(line -> line.contains(marker)).orElse(false));
    }

    @Test
    void aCommandInsideTheDeadlineAnswersLikeThePlainRunner() {
        var output = HostAdapters.boundedRunner(Duration.ofSeconds(10)).run(List.of("sh", "-c", "echo out; echo err 1>&2; exit 3")).unwrap();

        assertThat(output.exit()).isEqualTo(3);
        assertThat(output.output()).contains("out").contains("err");
    }

    @Test
    void aCommandPastTheDeadlineIsAFailureAndTheCallReturnsAtTheDeadline() {
        var result = assertTimeoutPreemptively(GUARD, () -> HostAdapters.boundedRunner(LIMIT).run(List.of("sleep", "20.11")));

        assertThat(result.isFailure()).isTrue();
        assertThat(messageOf(result)).contains("sleep 20.11").contains("deadline");
    }

    @Test
    void aCommandPastTheDeadlineLeavesNoProcessOfItsTreeBehind() {
        var result = assertTimeoutPreemptively(GUARD, () -> HostAdapters.boundedRunner(LIMIT).run(List.of("sh", "-c", "sleep 21.13 & wait")));

        assertThat(result.isFailure()).isTrue();
        assertTimeoutPreemptively(GUARD, () -> {
            while (alive("sleep 21.13")) {
                Thread.sleep(50);
            }
        });
    }

    @Test
    void aCommandThatCannotBeStartedIsAFailureNotADeadline() {
        var result = HostAdapters.boundedRunner(Duration.ofSeconds(10)).run(List.of("/nonexistent/temper-no-such-command"));

        assertThat(result.isFailure()).isTrue();
        assertThat(messageOf(result)).doesNotContain("deadline");
    }

    /// C-V241-R1 item 4: a cancelled prepare interrupts the thread that waits on git; the tree of that git goes with it, not only the one a deadline kills.
    @Test
    void aCallerThatIsInterrupted_takesTheProcessTreeOfItsCommandWithIt() throws Exception {
        var outcome = new CompletableFuture<Result<CommandOutput>>();
        var caller = Thread.ofVirtual().start(() -> outcome.complete(HostAdapters.boundedRunner(Duration.ofSeconds(120)).run(List.of("sh", "-c", "sleep 23.19 & wait"))));

        assertTimeoutPreemptively(GUARD, () -> {
            while (!alive("sleep 23.19")) {
                Thread.sleep(50);
            }
        });
        caller.interrupt();
        assertTimeoutPreemptively(GUARD, () -> {
            while (alive("sleep 23.19")) {
                Thread.sleep(50);
            }
        });
        assertThat(outcome.get(15, TimeUnit.SECONDS).isFailure()).as("an interrupted call is a failure, never a partial output").isTrue();
    }
}
