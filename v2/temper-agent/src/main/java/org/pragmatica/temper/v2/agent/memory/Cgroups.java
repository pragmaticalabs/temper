package org.pragmatica.temper.v2.agent.memory;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;

import static org.pragmatica.lang.Result.success;


/// The cgroup v2 tree as the agent reads it. A cgroup is named by its path under the cgroup root (`temper.slice`,
/// `temper.slice/temper-job-7.service`); the agent names a job's cgroups from its job book, so nothing is matched by a label
/// (D714).
public record Cgroups(HostFiles files) {
    /// The queue's slice: the total `Q` is its `memory.max` and the residue its pinned bytes. The agent's own unit is not named here: it is
    /// where the kernel says it is (`AgentCgroup`), and the agent refuses to start outside this slice.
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
        return HostText.read(files, HostPath.CGROUP_MEMORY_MAX, cgroup).flatMap(HostTable::number);
    }

    /// D712: what the queue partition holds beyond the agent and the job cgroups the book names. Never negative (see
    /// `Headroom.residue`). A job cgroup that is not there (the grant is written and the unit not started, or the unit is gone
    /// before the seal) is a job that pins nothing (`jobPinned`).
    public Result<Long> residue(String queue, String agent, List<String> jobs) {
        return Result.all(pinned(queue),
                          pinned(agent),
                          Result.allOf(jobs.stream().map(this::jobPinned).toList()))
                     .map(Headroom::residue);
    }

    /// The `partitions{queue,login,standing}` of the poll body, read as the pinned bytes of the three slices (marked guess:
    /// the design names the fields, D1005, not their unit; swap is not added). The login and standing slices are the host's own
    /// (a host with no login session has no `user.slice` of bytes): the host's proof that one is absent is zero pinned bytes there
    /// (MARKED GUESS G7, as a job's cgroup), while the queue slice, which the residue is read from, must be there.
    public Result<Partitions> partitions() {
        return Result.all(pinned(QUEUE), jobPinned(LOGIN), jobPinned(STANDING)).map(Partitions::partitions);
    }

    /// The pinned bytes of a job's cgroup. A cgroup the host answers "no such file" for holds no bytes of the queue slice, so it
    /// subtracts zero from the residue: the host's proof of absence is a measurement, not an absorbed failure (design-out, no
    /// recovery). Both files report the absence, so the failure is a composite whose every leaf is `Absent`. The guarantee is
    /// that the job still counts its granted `b` in the book, so nothing is admitted against its size; every other way the
    /// read can end (`Unreadable`, a text that is not the kernel's, one file absent and the other unreadable) stays a failure,
    /// since a cgroup that cannot be seen is not an empty one (C-S2-HOSTREAD).
    private Result<Long> jobPinned(String cgroup) {
        return pinned(cgroup).fold(Cgroups::absentPinsNothing, Result::success);
    }

    private static Result<Long> absentPinsNothing(Cause cause) {
        return cause.stream()
                    .allMatch(Absent.class::isInstance)
               ? success(0L)
               : cause.result();
    }

    private Result<Long> current(String cgroup) {
        return HostText.read(files, HostPath.CGROUP_MEMORY_CURRENT, cgroup).flatMap(HostTable::number);
    }

    private Result<MemoryStat> stat(String cgroup) {
        return MemoryStat.memoryStat(files, cgroup);
    }
}
