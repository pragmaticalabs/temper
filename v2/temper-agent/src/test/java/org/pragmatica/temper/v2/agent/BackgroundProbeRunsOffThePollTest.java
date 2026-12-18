package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.BackgroundProbe;
import org.pragmatica.temper.v2.agent.adapter.ProbeFile;
import org.pragmatica.temper.v2.agent.book.ProbeOutcome;
import org.pragmatica.temper.v2.agent.book.ProbeStore;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.DockerProbe;
import org.pragmatica.temper.v2.agent.unit.PinnedImage;
import org.pragmatica.temper.v2.agent.unit.TicketProbe;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// #414: the docker probe off the poll thread. A ticket's probe is submitted once at a time, a probe that throws leaves no running mark (the next `begin` submits it again), and a stored outcome is final:
/// a second outcome for the ticket is refused and the first stays. The docker probe is the real one over a runner the test controls; the executor is a real thread pool that counts its submissions; every wait is bounded.
class BackgroundProbeRunsOffThePollTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final long WAIT_SECONDS = 10;

    /// A real pool of two threads (so a duplicate submission would run beside the first) that counts what it was given and signals each finished task, whether it ended or threw.
    private static final class Pool extends ThreadPoolExecutor {
        final AtomicInteger submitted = new AtomicInteger();
        private volatile CountDownLatch finished = new CountDownLatch(1);

        Pool() {
            super(2, 2, 1, TimeUnit.MINUTES, new LinkedBlockingQueue<>(), task -> Thread.ofPlatform().daemon().name("probe-test").uncaughtExceptionHandler((thread, failure) -> {}).unstarted(task));
        }

        @Override
        public void execute(Runnable task) {
            submitted.incrementAndGet();
            super.execute(task);
        }

        @Override
        protected void afterExecute(Runnable task, Throwable thrown) {
            finished.countDown();
        }

        /// Waits for the task submitted since the last call to end, then arms the next wait.
        void awaitFinished() throws InterruptedException {
            assertThat(finished.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("the probe task ends").isTrue();
            finished = new CountDownLatch(1);
        }
    }

    /// The docker the probe talks to: counts the `run` commands (one per probe that got as far as starting a container), may block the first of them on a latch, and may throw on the first.
    private static final class Docker implements CommandRunner {
        final AtomicInteger runs = new AtomicInteger();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        private final boolean blocks;
        private final boolean throwsOnce;
        private final int exit;

        Docker(boolean blocks, boolean throwsOnce, int exit) {
            this.blocks = blocks;
            this.throwsOnce = throwsOnce;
            this.exit = exit;
        }

        @Override
        public Result<CommandOutput> run(List<String> argv) {
            if (!argv.contains("run")) {
                return Result.success(CommandOutput.commandOutput(0, "[]"));
            }
            var nth = runs.incrementAndGet();
            entered.countDown();
            if (blocks && nth == 1) {
                await();
            }
            if (throwsOnce && nth == 1) {
                throw new IllegalStateException("the runner blew up");
            }
            return Result.success(CommandOutput.commandOutput(exit, exit == 0 ? "" : "docker: cannot place a container"));
        }

        private void await() {
            try {
                assertThat(release.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static TicketProbe over(Docker docker, ProbeStore store, Pool pool) {
        return BackgroundProbe.backgroundProbe(DockerProbe.dockerProbe(docker, "1002", PinnedImage.REQUIRED, PinnedImage.POSTGRES, store, alarm -> {}), store, pool);
    }

    @Test
    void aSecondBegin_whileTheFirstProbeIsRunning_submitsNoSecondProbe(@TempDir Path root) throws Exception {
        var pool = new Pool();
        var docker = new Docker(true, false, 0);
        var store = ProbeFile.probeFile(root);
        var probe = over(docker, store, pool);
        Files.createDirectories(root.resolve(ID.value()));

        try {
            assertThat(probe.begin(ID).isSuccess()).isTrue();
            assertThat(docker.entered.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("the first probe is inside docker").isTrue();
            assertThat(probe.begin(ID).isSuccess()).isTrue();
            assertThat(probe.done(ID).unwrap()).as("not done while the probe runs").isFalse();
            assertThat(pool.submitted.get()).as("one submission for the two begins").isEqualTo(1);

            docker.release.countDown();
            pool.awaitFinished();

            assertThat(probe.done(ID).unwrap()).isTrue();
            assertThat(docker.runs.get()).as("one container was started for the ticket").isEqualTo(1);
        } finally {
            docker.release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void aProbeThatThrows_leavesNoRunningMark_soTheNextBeginSubmitsItAgain(@TempDir Path root) throws Exception {
        var pool = new Pool();
        var docker = new Docker(false, true, 0);
        var store = ProbeFile.probeFile(root);
        var probe = over(docker, store, pool);
        Files.createDirectories(root.resolve(ID.value()));

        try {
            assertThat(probe.begin(ID).isSuccess()).isTrue();
            pool.awaitFinished();

            assertThat(probe.done(ID).unwrap()).as("the thrown probe recorded nothing").isFalse();
            assertThat(probe.begin(ID).isSuccess()).isTrue();
            pool.awaitFinished();

            assertThat(pool.submitted.get()).as("the retry was submitted: the failed probe was not left marked as running").isEqualTo(2);
            assertThat(probe.done(ID).unwrap()).isTrue();
            assertThat(store.find(ID).unwrap().unwrap().kind()).isEqualTo(ProbeOutcome.Kind.PASSED);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aStoredOutcome_isFinal_aSecondOneIsRefusedAndTheFirstStays_andNoProbeIsSubmittedForIt(@TempDir Path root) throws Exception {
        var pool = new Pool();
        var docker = new Docker(false, false, 1);
        var store = ProbeFile.probeFile(root);
        var probe = over(docker, store, pool);
        Files.createDirectories(root.resolve(ID.value()));

        try {
            assertThat(probe.begin(ID).isSuccess()).isTrue();
            pool.awaitFinished();

            assertThat(store.find(ID).unwrap().unwrap().kind()).isEqualTo(ProbeOutcome.Kind.UNAVAILABLE);
            assertThat(store.record(ID, ProbeOutcome.passed()).isFailure()).as("a second outcome is refused").isTrue();
            assertThat(store.find(ID).unwrap().unwrap().kind()).as("the first outcome stays").isEqualTo(ProbeOutcome.Kind.UNAVAILABLE);
            assertThat(probe.begin(ID).isSuccess()).isTrue();
            assertThat(pool.submitted.get()).as("a ticket with an outcome is not probed again").isEqualTo(1);
            assertThat(docker.runs.get()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
