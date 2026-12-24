package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.DriftSource;
import org.pragmatica.temper.v2.agent.adapter.HostDrift;
import org.pragmatica.temper.v2.agent.adapter.HostPollSource;
import org.pragmatica.temper.v2.agent.adapter.LoggedDrift;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.WiredFixture.PLENTY;

/// The drift guard is read at EVERY poll, before the offer is built (design D675-703, C-PROD-PATH): the poll source runs the real `HostDrift`
/// (`Drift.read` over a fake host) and the offer follows what that read says at that poll. A difference between the host and the terms offers
/// `H=0` and lists `partition-drift`; a read that cannot be made offers `H=0` too (fail closed), never the last good value; a drift that
/// clears offers again at the next poll. The drift host and the poll host are two fake roots: `HostDrift` takes its own files, tree and runner.
class DriftIsReadAtEveryPollTest {
    private static final long QUIET_H = 8 * GIB;

    private static FakeHost pollHost(Path root) {
        return WiredFixture.quiet(root)
                           .cgroup(Cgroups.LOGIN, 3 * GIB, FakeHost.stat(0, 0, 0, 0, 0))
                           .cgroup(Cgroups.STANDING, 4 * GIB, FakeHost.stat(0, 0, 0, 0, 0));
    }

    private static HostPollSource source(Path root, DriftFixture drift) {
        var host = HostDrift.hostDrift(drift.host.files(), drift.tree(), drift.commands, () -> success(DriftFixture.terms()));

        return WiredFixture.source(pollHost(root), FakeTickets.empty(), PLENTY, Refusals.refusals(_ -> {}), host, new ArrayList<>());
    }

    @Test
    void aCleanHost_offersItsHeadroomAndListsNoAlarm(@TempDir Path root, @TempDir Path driftRoot) {
        var body = source(root, DriftFixture.clean(driftRoot)).snapshot(1).unwrap();

        assertThat(body.h()).isEqualTo(QUIET_H);
        assertThat(body.localAlarms()).isEmpty();
    }

    @Test
    void aPartitionWhoseMemoryMaxDiffersFromTheTerms_offersHZeroAtTheNextPollAndListsPartitionDrift(@TempDir Path root, @TempDir Path driftRoot) {
        var drift = DriftFixture.clean(driftRoot);
        var source = source(root, drift);

        assertThat(source.snapshot(1).unwrap().h()).as("the read before the change").isEqualTo(QUIET_H);
        drift.memoryMax("system.slice", DriftFixture.S + 1);
        var body = source.snapshot(2).unwrap();

        assertThat(body.h()).isZero();
        assertThat(body.localAlarms()).containsExactly("partition-drift", "drift: system.slice memory.max is 6000000001, the terms say 6000000000");
    }

    @Test
    void aDriftReadThatFails_offersHZeroNotTheLastGoodValue(@TempDir Path root, @TempDir Path driftRoot) {
        var drift = DriftFixture.clean(driftRoot);
        var source = source(root, drift);

        assertThat(source.snapshot(1).unwrap().h()).as("the last good value").isEqualTo(QUIET_H);
        drift.remove(HostPath.CGROUP_MEMORY_MAX.in("system.slice").unwrap());
        var second = source.snapshot(2);

        assertThat(second.isSuccess()).as("a drift read that fails still polls, offering H=0").isTrue();
        assertThat(second.unwrap().h()).as("fail closed: never the last good value").isZero();
        assertThat(second.unwrap().localAlarms()).hasSize(2).startsWith("partition-drift");
        assertThat(second.unwrap().localAlarms().getLast()).startsWith("drift: drift read failed: ");
    }

    @Test
    void aDriftThatClears_offersAgainAtTheNextPoll(@TempDir Path root, @TempDir Path driftRoot) {
        var drift = DriftFixture.clean(driftRoot).memoryMax("system.slice", DriftFixture.S + 1);
        var source = source(root, drift);

        assertThat(source.snapshot(1).unwrap().h()).as("while it drifts").isZero();
        drift.memoryMax("system.slice", DriftFixture.S);
        var body = source.snapshot(2).unwrap();

        assertThat(body.h()).isEqualTo(QUIET_H);
        assertThat(body.localAlarms()).isEmpty();
    }

    @Test
    void aDriftThatFailsToReadAndThenReads_offersAgain(@TempDir Path root, @TempDir Path driftRoot) {
        var drift = DriftFixture.clean(driftRoot);
        var source = source(root, drift);
        var path = HostPath.CGROUP_MEMORY_MAX.in("system.slice").unwrap();

        drift.remove(path);
        assertThat(source.snapshot(1).unwrap().h()).as("while the read fails").isZero();
        drift.memoryMax("system.slice", DriftFixture.S);

        assertThat(source.snapshot(2).unwrap().h()).isEqualTo(QUIET_H);
    }

    @Test
    void theLoopAgentMainBuilds_readsDriftThroughHostDrift(@TempDir Path home) {
        var loop = AgentMain.assemble(Map.of("TEMPER_AGENT_KEY", EntryFixtures.KEY_VALUE, "TEMPER_AGENT_HOST", "h", "HOME", home.toString(),
                                             "TEMPER_AGENT_UID", "1001", "TEMPER_AGENT_GIT_MAX", "536870912", "TEMPER_AGENT_JOB_SCRIPT", "/home/temper/.temper/agent/job.sh"), MountFixture.clean(home), AgentSeams.production()).unwrap();

        DriftSource wired = ((HostPollSource) loop.source()).drift();

        assertThat(wired).as("<<the drift read is journaled when it fails (R-DRIFT-1, #314)>>").isInstanceOf(LoggedDrift.class);
        assertThat(((LoggedDrift) wired).source()).isInstanceOf(HostDrift.class);
    }
}
