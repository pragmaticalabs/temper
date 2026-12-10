package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.Admission;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

/// The AD3 fixture. Q = `queueMax`, A = 1 GiB, and `HOLDER` (1 GiB) is pinned in the queue slice by neither the agent nor a job,
/// so the residue is 1 GiB and H = Q - 2 GiB whatever the running jobs pin. Paths come from `HostPath`, `BookPaths` and `Cgroups`, never
/// from the fixture.
final class BookFixture {
    static final long GIB = 1L << 30;
    static final String AGENT = "temper.slice/temper-agent.service";
    /// The agent as the kernel would say it for a unit placed directly in the queue's slice (`/proc/self/cgroup`): its jobs sit beside it.
    static final AgentCgroup AGENT_CG = AgentCgroup.agentCgroup("/" + AGENT).unwrap();
    static final long A = GIB;
    static final long HOLDER = GIB;
    static final long SEQ = 7;
    static final long DEFAULT_QUEUE_MAX = 10 * GIB;
    static final long DEFAULT_MEM_TOTAL = 16 * GIB;
    private static final long AGENT_PINNED = GIB;
    private static final String SHA = "a".repeat(40);

    private BookFixture() {}

    /// Q = 10 GiB, MemTotal = 16 GiB, no running job: H = 8 GiB, the bound 12 GiB.
    static FakeHost host(Path root) {
        return host(root, DEFAULT_QUEUE_MAX, DEFAULT_MEM_TOTAL, Map.of());
    }

    static FakeHost host(Path root, long queueMax) {
        return host(root, queueMax, DEFAULT_MEM_TOTAL, Map.of());
    }

    static FakeHost host(Path root, long queueMax, long memTotal, Map<String, Long> runningPinned) {
        var jobs = runningPinned.values().stream().mapToLong(Long::longValue).sum();
        var host = FakeHost.under(root)
                           .file(HostPath.MEMINFO.path(), memInfo(memTotal))
                           .memoryMax(Cgroups.QUEUE, queueMax)
                           .cgroup(Cgroups.QUEUE, HOLDER + AGENT_PINNED + jobs, zeros())
                           .cgroup(AGENT, AGENT_PINNED, zeros());
        runningPinned.forEach((id, pinned) -> host.cgroup(BookFixture.AGENT_CG.jobCgroup(FakeTickets.id(id)), pinned, zeros()));
        return host;
    }

    /// A whole `/proc/meminfo` as the grammar requires it (`MemTotal`, `MemFree`, `KReclaimable`): the admission reads only `MemTotal`.
    static String memInfo(long memTotal) {
        return "MemTotal:       " + memTotal / 1024 + " kB\nMemFree:        1 kB\nKReclaimable:   1 kB\n";
    }

    /// The queue slice pins `queuePinned` bytes in total: a residue that grows after a decision.
    static FakeHost queuePinned(FakeHost host, long queuePinned) {
        return host.cgroup(Cgroups.QUEUE, queuePinned, zeros());
    }

    static Admission admission(FakeHost host, FakeTickets tickets) {
        return Admission.admission(host.files(), BookStores.jsonStore(tickets), AGENT_CG, A).unwrap();
    }

    static Offer offer(String id, long budget) {
        return offer(id, budget, false, Option.some(3600));
    }

    static Offer exclusive(String id) {
        return offer(id, GIB, true, Option.some(3600));
    }

    /// The offer of `id` as the queue re-offers it with a different `seq` (a new CAS winner).
    static Offer reoffer(String id, long budget, long seq) {
        return offer(id, seq, budget, false, Option.some(3600));
    }

    static Offer offer(String id, long budget, boolean exclusive, Option<Integer> runDeadlineSeconds) {
        return offer(id, SEQ, budget, exclusive, runDeadlineSeconds);
    }

    /// An offer whose Spec asks for `--net isolated`, with a run deadline and room on the host.
    static Offer isolated(String id, long budget, boolean exclusive) {
        return offer(id, SEQ, budget, exclusive, Option.some(3600), "isolated");
    }

    private static Offer offer(String id, long seq, long budget, boolean exclusive, Option<Integer> runDeadlineSeconds) {
        return offer(id, seq, budget, exclusive, runDeadlineSeconds, "host");
    }

    private static Offer offer(String id, long seq, long budget, boolean exclusive, Option<Integer> runDeadlineSeconds, String net) {
        return Offer.offer(TicketId.fromWire(id), seq, spec(exclusive, runDeadlineSeconds, net), budget, UtcInstant.fromWire("2026-12-03T12:00:00Z"), "source-sha256");
    }

    private static Spec spec(boolean exclusive, Option<Integer> runDeadlineSeconds, String net) {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", List.of("verify"), List.of(), List.of(), Option.none(), 1, false, List.of(), exclusive, net, runDeadlineSeconds),
                          64 * GIB)
                   .unwrap();
    }

    private static Map<String, Long> zeros() {
        return FakeHost.stat(0, 0, 0, 0, 0);
    }
}
