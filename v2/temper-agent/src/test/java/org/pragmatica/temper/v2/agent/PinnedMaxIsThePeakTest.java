package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.lang.reflect.Proxy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.EntryFixtures.Calls;
import org.pragmatica.temper.v2.agent.adapter.LoopRunner;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.adapter.PinnedSampler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;

/// Auto-sizing S1 (asz1 design section 1): `s` is the max over the run of `pinned(job cgroup)`, read by ONE sampler on its own fixed 1 s schedule. It keeps the max (and writes it to `<out>/<id>/own-pinned.max` on growth),
/// a restarted agent merges by max, a cgroup that is not there is a missed tick and never a 0 sample, and the poll loop's backoff does not slow it. Guarantee: `s` is at most the true pinned peak (a spike between two ticks is
/// missed, never invented). The sampler's API here is lane A's proposal (marked guess): `tick()` is one second of the schedule, `max`/`sampledSeconds` are what the seal reads.
class PinnedMaxIsThePeakTest {
    private static final long GIB = 1L << 30;
    private static final String JOB = BookFixture.AGENT_CG.jobCgroup(EntryFixtures.ID);

    private static FakeHost pinned(FakeHost host, long bytes) {
        return host.cgroup(JOB, bytes, FakeHost.stat(0, 0, 0, 0, 0));
    }

    private static PinnedSampler sampler(FakeHost host, Path out) {
        return PinnedSampler.pinnedSampler(host.files(), out, BookFixture.AGENT_CG, () -> List.of(EntryFixtures.ID));
    }

    @Test
    void theMax_isThePeakOfTheRun_notTheLastSample(@TempDir Path root) {
        var host = FakeHost.under(root);
        var sampler = sampler(host, root.resolve("out"));

        pinned(host, GIB);
        sampler.tick();
        pinned(host, 6 * GIB);
        sampler.tick();
        pinned(host, 2 * GIB);
        sampler.tick();

        assertThat(sampler.max(EntryFixtures.ID)).isEqualTo(Option.some(6 * GIB));
        assertThat(sampler.sampledSeconds(EntryFixtures.ID)).isEqualTo(Option.some(3L));
    }

    @Test
    void theMax_isWrittenOnGrowth_toOwnPinnedMax(@TempDir Path root) throws Exception {
        var host = FakeHost.under(root);
        var out = root.resolve("out");
        var sampler = sampler(host, out);

        pinned(host, 6 * GIB);
        sampler.tick();
        pinned(host, 2 * GIB);
        sampler.tick();

        var file = out.resolve(EntryFixtures.ID.value()).resolve("own-pinned.max");

        assertThat(file).exists();
        assertThat(Files.readString(file).lines().findFirst()).contains(Long.toString(6 * GIB));
        assertThat(out.resolve(EntryFixtures.ID.value())).isDirectoryNotContaining("glob:**.tmp");
    }

    @Test
    void aRestartedAgent_mergesByMax_andNeverLowersIt(@TempDir Path root) {
        var host = FakeHost.under(root);
        var out = root.resolve("out");

        pinned(host, 6 * GIB);
        sampler(host, out).tick();

        var restarted = sampler(host, out);

        pinned(host, 3 * GIB);
        restarted.tick();

        assertThat(restarted.max(EntryFixtures.ID)).isEqualTo(Option.some(6 * GIB));
    }

    @Test
    void anAbsentCgroup_isAMissedTick_neverAZeroSample(@TempDir Path root) {
        var host = FakeHost.under(root);
        var sampler = sampler(host, root.resolve("out"));

        pinned(host, 2 * GIB);
        sampler.tick();
        host.gone(JOB);
        sampler.tick();
        sampler.tick();
        sampler.tick();

        assertThat(sampler.sampledSeconds(EntryFixtures.ID)).isEqualTo(Option.some(1L));
        assertThat(sampler.max(EntryFixtures.ID)).isEqualTo(Option.some(2 * GIB));
    }

    @Test
    void aJobNeverSeen_hasNoFigures_notZero(@TempDir Path root) {
        var sampler = sampler(FakeHost.under(root), root.resolve("out"));

        sampler.tick();
        sampler.tick();

        assertThat(sampler.max(EntryFixtures.ID)).isEqualTo(Option.none());
        assertThat(sampler.sampledSeconds(EntryFixtures.ID)).isEqualTo(Option.none());
    }

    @Test
    void thePollLoopInBackoff_doesNotStopTheSampler(@TempDir Path root) {
        var host = pinned(FakeHost.under(root), 4 * GIB);
        var sampler = sampler(host, root.resolve("out"));
        var scheduled = new Scheduled();
        var waits = new ArrayList<Duration>();
        var remaining = new AtomicInteger(3);

        sampler.start(scheduled.executor());
        LoopRunner.run(rejectedLoop(), duration -> {
            waits.add(duration);
            return success(unit());
        }, () -> 0, _ -> {}, _ -> {}, () -> remaining.getAndDecrement() > 0);

        assertThat(waits).containsOnly(Duration.ofSeconds(60));
        assertThat(scheduled.calls).as("one task on the sampler's own fixed-rate schedule").hasSize(1);
        assertThat(scheduled.calls.getFirst().period()).isEqualTo(1L);
        assertThat(scheduled.calls.getFirst().unit()).isEqualTo(TimeUnit.SECONDS);

        scheduled.calls.getFirst().task().run();
        scheduled.calls.getFirst().task().run();
        scheduled.calls.getFirst().task().run();
        scheduled.calls.getFirst().task().run();

        assertThat(sampler.sampledSeconds(EntryFixtures.ID)).isEqualTo(Option.some(4L));
    }

    private static PollLoop rejectedLoop() {
        var calls = new Calls();

        return PollLoop.pollLoop(EntryFixtures.source(calls),
                                 body -> AgentError.KeyRejected.keyRejected(401).result(),
                                 new EntryFixtures.RecordingBook(calls, List.of()),
                                 EntryFixtures.extras(calls),
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 EntryFixtures.recordingOnly(calls));
    }

    /// An executor that only records what is scheduled at a fixed rate: the test runs the task, so no time passes.
    private static final class Scheduled {
        record Call(Runnable task, long initial, long period, TimeUnit unit) {}

        final List<Call> calls = new ArrayList<>();

        ScheduledExecutorService executor() {
            return (ScheduledExecutorService) Proxy.newProxyInstance(getClass().getClassLoader(),
                                                                     new Class<?>[] {ScheduledExecutorService.class},
                                                                     (proxy, method, args) -> {
                                                                         if (method.getName().equals("scheduleAtFixedRate")) {
                                                                             calls.add(new Call((Runnable) args[0], (Long) args[1], (Long) args[2], (TimeUnit) args[3]));
                                                                             return null;
                                                                         }
                                                                         throw new UnsupportedOperationException(method.getName());
                                                                     });
        }
    }
}
