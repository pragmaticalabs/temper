package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.adapter.ImageGate;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.Failures;
import org.pragmatica.temper.v2.agent.adapter.HostPollSource;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.adapter.Overbooking;
import org.pragmatica.temper.v2.agent.adapter.Unknowns;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.HostClock;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.WiredFixture.PLENTY;

/// C-CG (CTO ruling 2026-12-10), the bigboy defect: the agent is a user unit of uid `temper`, so the kernel puts it at
/// `temper.slice/user@1002.service/app.slice/temper-agent.service`; it read `temper.slice/temper-agent.service/memory.current` (spelled, not
/// asked), failed every poll, and `temper hosts` stayed empty. Invariants, each over the REAL captures of that host
/// (`src/test/resources/bigboy-2026-12-10`): the agent's cgroup is what `/proc/self/cgroup` says and only a single cgroup v2 line under
/// `temper.slice` is accepted (else the start is refused); its jobs are named beside it; and a headroom read that fails does not silence the poll.
class AgentCgroupFromTheKernelTest {
    private static final String HEADROOM_UNKNOWN = "headroom-unknown";
    private static final long MIB = 1L << 20;

    private static String agentFile(String name) {
        return BigboyCapture.text(name);
    }

    /// The live host as captured: the agent and the queue slice are where the kernel put them, with the files it printed.
    private static FakeHost bigboy(Path root) {
        var agent = BigboyCapture.UNIT;

        return WiredFixture.quiet(root)
                           .file(HostPath.PROC_SELF_CGROUP.path(), BigboyCapture.PROC_SELF_CGROUP)
                           .file(HostPath.CGROUP_MEMORY_MAX.in(Cgroups.QUEUE).unwrap(), agentFile("queue-memory.max.txt"))
                           .file(HostPath.CGROUP_MEMORY_CURRENT.in(Cgroups.QUEUE).unwrap(), agentFile("queue-memory.current.txt"))
                           .file(HostPath.CGROUP_MEMORY_STAT.in(Cgroups.QUEUE).unwrap(), agentFile("queue-memory.stat.txt"))
                           .file(HostPath.CGROUP_MEMORY_CURRENT.in(agent).unwrap(), agentFile("agent-memory.current.txt"))
                           .file(HostPath.CGROUP_MEMORY_STAT.in(agent).unwrap(), agentFile("agent-memory.stat.txt"));
    }

    private static HostPollSource source(FakeHost host) {
        var cgroup = AgentCgroup.read(host.files()).unwrap();
        var tickets = FakeTickets.empty();

        return HostPollSource.hostPollSource(host.files(),
                                             BookStores.jsonStore(tickets),
                                             tickets,
                                             cgroup,
                                             PLENTY,
                                             WiredFixture.terms(),
                                             Refusals.refusals(_ -> {}),
                                             Unknowns.unknowns(), Overbooking.overbooking(HostClock.system()),
                                             Failures.failures(),
                                             WiredFixture.quietRestarts(),
                                             WiredFixture.quietDrift(),
                                             alarm -> {}, ImageGate.unguarded(), WiredFixture.noMirrors());
    }

    /// The poll of `epoch`: it must commit (an assertion, so a poll that fails is a red test and not an exception).
    private static PollBody committed(HostPollSource source, long epoch) {
        var polled = source.snapshot(epoch);

        assertThat(polled.isSuccess()).as("the poll commits: the host is alive").isTrue();

        return polled.unwrap();
    }

    private static void remove(Path root, String hostPath) throws IOException {
        Files.delete(root.resolve("." + hostPath).normalize());
    }

    @Test
    void theRealCaptureNamesTheAgentsUnitAndTheParentItsJobsShare(@TempDir Path root) {
        var cgroup = AgentCgroup.read(bigboy(root).files()).unwrap();

        assertThat(cgroup.unit()).isEqualTo(BigboyCapture.UNIT);
        assertThat(cgroup.parent()).isEqualTo(BigboyCapture.JOB_PARENT);
        assertThat(cgroup.jobCgroup(FakeTickets.id("g00000000001"))).isEqualTo(BigboyCapture.JOB_PARENT + "/temper-job-g00000000001.service");
    }

    @Test
    void thePollOverTheRealCaptureIsTheHostsRealHeadroom(@TempDir Path root) {
        var queue = BigboyCapture.pinned(agentFile("queue-memory.current.txt"), agentFile("queue-memory.stat.txt"));
        var agent = BigboyCapture.pinned(agentFile("agent-memory.current.txt"), agentFile("agent-memory.stat.txt"));
        var max = Long.parseLong(agentFile("queue-memory.max.txt").trim());
        var residue = Math.max(0, queue - agent);

        var body = committed(source(bigboy(root)), 1);

        assertThat(body.localAlarms()).isEmpty();
        assertThat(body.pinnedResidue()).isEqualTo(residue);
        assertThat(body.h()).isEqualTo(max - BookFixture.A - residue);
        assertThat(body.free()).isEqualTo(body.h());
        assertThat(body.partitions().queue()).isEqualTo(queue);
    }

    @Test
    void aJobBesideTheAgentIsSubtractedFromTheResidue(@TempDir Path root) {
        var jobs = AgentCgroup.read(bigboy(root).files()).unwrap();
        var tickets = FakeTickets.empty().accepted("g00000000001", 1, GIB).granted("g00000000001", GIB);
        var host = bigboy(root).cgroup(jobs.jobCgroup(FakeTickets.id("g00000000001")), MIB, FakeHost.stat(0, 0, 0, 0, 0));
        var without = committed(source(bigboy(root.resolve("without")), tickets), 1);
        var with = committed(source(host, tickets), 1);

        assertThat(with.pinnedResidue()).as("the job's 1 MiB is the job's, not the residue's").isEqualTo(without.pinnedResidue() - MIB);
    }

    private static HostPollSource source(FakeHost host, FakeTickets tickets) {
        return HostPollSource.hostPollSource(host.files(),
                                             BookStores.jsonStore(tickets),
                                             tickets,
                                             AgentCgroup.read(host.files()).unwrap(),
                                             PLENTY,
                                             WiredFixture.terms(),
                                             Refusals.refusals(_ -> {}),
                                             Unknowns.unknowns(), Overbooking.overbooking(HostClock.system()),
                                             Failures.failures(),
                                             WiredFixture.quietRestarts(),
                                             WiredFixture.quietDrift(),
                                             alarm -> {}, ImageGate.unguarded(), WiredFixture.noMirrors());
    }

    @ParameterizedTest
    @ValueSource(strings = {
    "12:memory:/user.slice\n0::/temper.slice/user@1002.service/app.slice/temper-agent.service\n",
    "11:memory:/temper.slice/user@1002.service/app.slice/temper-agent.service\n",
    "1::/temper.slice/user@1002.service/app.slice/temper-agent.service\n",
    "0::/temper.slice/a.service\n0::/temper.slice/b.service\n",
    "0::temper.slice/user@1002.service/app.slice/temper-agent.service\n",
    "0::/\n",
    ""})
    void aV1HybridOrMalformedProcSelfCgroupIsAStartupRefusal(String text, @TempDir Path home) {
        var host = FakeHost.under(home).file(HostPath.PROC_SELF_CGROUP.path(), text);

        assertThat(AgentCgroup.read(host.files()).isFailure()).as("read of " + text).isTrue();
        assertThat(AgentMain.assemble(environment(home), MountFixture.with(home, MountFixture.CLEAN, text), AgentSeams.production()).isFailure())
        .as("assemble over " + text)
        .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
    "0::/user.slice/user-1001.slice/user@1001.service/app.slice/temper-agent.service\n",
    "0::/system.slice/temper-agent.service\n",
    "0::/temper.slice\n",
    "0::/temper.slice-other/user@1002.service/app.slice/temper-agent.service\n",
    "0::/other/temper.slice/temper-agent.service\n"})
    void anAgentOutsideTheQueuesSliceIsAStartupRefusal(String text, @TempDir Path home) {
        var host = FakeHost.under(home).file(HostPath.PROC_SELF_CGROUP.path(), text);

        assertThat(AgentCgroup.read(host.files()).isFailure()).as("read of " + text).isTrue();
        assertThat(AgentMain.assemble(environment(home), MountFixture.with(home, MountFixture.CLEAN, text), AgentSeams.production()).isFailure())
        .as("assemble over " + text)
        .isTrue();
    }

    @Test
    void theRealCaptureIsAcceptedAtStartup(@TempDir Path home) {
        assertThat(AgentMain.assemble(environment(home),
                                      MountFixture.with(home, MountFixture.CLEAN, BigboyCapture.PROC_SELF_CGROUP),
                                      AgentSeams.production())
                            .isSuccess()).isTrue();
    }

    @Test
    void aMissingMetricFileStillPollsWithTheHeadroomUnknown(@TempDir Path root) throws IOException {
        var host = bigboy(root);
        var path = HostPath.CGROUP_MEMORY_CURRENT.in(BigboyCapture.UNIT).unwrap();

        remove(root, path);
        var body = committed(source(host), 1);

        assertThat(body.h()).as("no capacity").isZero();
        assertThat(body.free()).isZero();
        assertThat(body.pinnedResidue()).isZero();
        assertThat(body.partitions()).isEqualTo(Partitions.partitions(0, 0, 0));
        assertThat(body.localAlarms()).contains(HEADROOM_UNKNOWN);
        assertThat(body.localAlarms()).anyMatch(text -> text.startsWith("headroom read failed:") && text.contains(path));
    }

    @Test
    void aMissingQueueCapIsTheSameUnknownHeadroomNotAFailedPoll(@TempDir Path root) throws IOException {
        var host = bigboy(root);

        remove(root, HostPath.CGROUP_MEMORY_MAX.in(Cgroups.QUEUE).unwrap());
        var body = committed(source(host), 1);

        assertThat(body.h()).isZero();
        assertThat(body.localAlarms()).contains(HEADROOM_UNKNOWN);
    }

    @Test
    void aLaterPollWithTheFileBackGivesCapacityAgain(@TempDir Path root) throws IOException {
        var host = bigboy(root);
        var path = HostPath.CGROUP_MEMORY_CURRENT.in(BigboyCapture.UNIT).unwrap();
        var source = source(host);

        remove(root, path);
        assertThat(committed(source, 1).h()).as("while the read fails").isZero();
        host.file(path, agentFile("agent-memory.current.txt"));
        var body = committed(source, 2);

        assertThat(body.h()).as("nothing is frozen at the unknown poll").isPositive();
        assertThat(body.free()).isPositive();
        assertThat(body.localAlarms()).doesNotContain(HEADROOM_UNKNOWN);
        assertThat(body.localAlarms()).noneMatch(text -> text.startsWith("headroom read failed:"));
    }

    @Test
    void theCauseLineIsOneLineOfBoundedWidth(@TempDir Path root) throws IOException {
        var host = bigboy(root);

        remove(root, HostPath.CGROUP_MEMORY_CURRENT.in(BigboyCapture.UNIT).unwrap());
        remove(root, HostPath.CGROUP_MEMORY_STAT.in(BigboyCapture.UNIT).unwrap());
        var body = committed(source(host), 1);

        assertThat(body.localAlarms()).allMatch(text -> !text.contains("\n") && text.length() <= Failures.WIDTH);
    }

    private static Map<String, String> environment(Path home) {
        return Map.of("TEMPER_AGENT_KEY", EntryFixtures.KEY_VALUE,
                      "TEMPER_AGENT_HOST", "h",
                      "HOME", home.toString(),
                      "TEMPER_AGENT_UID", "1001", "TEMPER_AGENT_GIT_MAX", "536870912",
                      "TEMPER_AGENT_JOB_SCRIPT", "/home/temper/.temper/agent/job.sh");
    }
}
