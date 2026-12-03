package org.pragmatica.temper.v2.agent.memory;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;


/// The cgroup v2 tree as the agent reads it. A cgroup is named by its path under the cgroup root (`temper.slice`,
/// `temper.slice/temper-job-7.service`); the agent names a job's cgroups from its job book, so nothing is matched by a label
/// (D714).
public record Cgroups(HostFiles files) {
    public static final String QUEUE = "temper.slice";
    public static final String LOGIN = "user.slice";
    public static final String STANDING = "system.slice";

    public Cgroups(HostFiles files) {
        this.files = files;
        Components.nonNull(this);
    }

    public static Cgroups cgroups(HostFiles files) {
        return new Cgroups(files);
    }

    /// IA'' pinned bytes of one cgroup, from its `memory.current` and `memory.stat`.
    public Result<Long> pinned(String cgroup) {
        return Result.all(current(cgroup), stat(cgroup)).flatMap(Pinned::pinned);
    }

    /// The cap the kernel enforces on the cgroup, as a measurement. `max` (no cap) is not a number, so it fails: there is no `Q`
    /// without a cap. Under C-AG4-R3 (b) the bound `Q` is the terms file's value, not this read (a `memory.max` raised out of
    /// band would raise `H` if it were the bound): WP6's drift guard compares this measurement with the terms value once the
    /// one terms parser lands (GAP-8: `DriftTerms` takes plain numbers until then).
    public Result<Long> memoryMax(String cgroup) {
        return files.read(HostPath.CGROUP_MEMORY_MAX.in(cgroup))
                    .flatMap(text -> HostText.number("memory.max", text));
    }

    /// D712: what the queue partition holds beyond the agent and the job cgroups the book names. Never negative (see
    /// `Headroom.residue`).
    public Result<Long> residue(String queue, String agent, List<String> jobs) {
        return Result.all(pinned(queue),
                          pinned(agent),
                          Result.allOf(jobs.stream().map(this::pinned).toList()))
                     .map(Headroom::residue);
    }

    /// The `partitions{queue,login,standing}` of the poll body, read as the pinned bytes of the three slices (marked guess:
    /// the design names the fields, D1005, not their unit; swap is not added).
    public Result<Partitions> partitions() {
        return Result.all(pinned(QUEUE), pinned(LOGIN), pinned(STANDING)).map(Partitions::partitions);
    }

    private Result<Long> current(String cgroup) {
        return files.read(HostPath.CGROUP_MEMORY_CURRENT.in(cgroup))
                    .flatMap(text -> HostText.number("memory.current", text));
    }

    private Result<MemoryStat> stat(String cgroup) {
        return files.read(HostPath.CGROUP_MEMORY_STAT.in(cgroup))
                    .flatMap(MemoryStat::memoryStat);
    }
}
