package org.pragmatica.temper.v2.agent.memory;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// Where the agent's own unit is, as the kernel says it (`/proc/self/cgroup`): the one source of the agent's cgroup, and of the cgroup its
/// job units share (they are units of the same user manager, so they sit beside the agent: `parent`). Nothing spells a unit's path from a
/// slice name: under a user manager the path is `temper.slice/user@<uid>.service/app.slice/temper-agent.service`, which no constant of the
/// agent could know. The text must be exactly one cgroup v2 line (the grammar refuses a v1 or hybrid host), and the path must be under
/// `Cgroups.QUEUE`, the queue total `Q` is the `memory.max` of (an agent outside it has no queue to be bounded by): either is a refusal at start.
///
/// `unit` and `parent` are cgroup names, as `HostPath.in` takes them (no leading slash).
public record AgentCgroup(String unit, String parent) {
    /// The name every job unit starts with, and the name every isolated job's slice starts with: `ComparisonCgroups` refuses a cgroup so named, so the two are spelled once, here.
    public static final String JOB_UNIT_PREFIX = "temper-job-";
    public static final String ISO_SLICE_PREFIX = "temper-iso-";

    private static final String UNDER_QUEUE = Cgroups.QUEUE + "/";

    public AgentCgroup(String unit, String parent) {
        this.unit = unit;
        this.parent = parent;
        Components.nonNull(this);
    }

    /// The agent's cgroup from `/proc/self/cgroup` of the host the files read.
    public static Result<AgentCgroup> read(HostFiles files) {
        return HostText.read(files, HostPath.PROC_SELF_CGROUP)
                       .flatMap(HostTable::text)
                       .flatMap(AgentCgroup::agentCgroup);
    }

    /// The agent's cgroup from the path the kernel gives (`/temper.slice/...`).
    public static Result<AgentCgroup> agentCgroup(String path) {
        return HostText.cgroupName(path)
                       .flatMap(AgentCgroup::underQueue)
                       .flatMap(name -> HostText.parentName(name).map(holder -> new AgentCgroup(name, holder)));
    }

    /// A running job's cgroup, named from the book and never matched by a label (D714); the unit is `temper-job-<id>` (D456).
    public String jobCgroup(TicketId id) {
        return parent + "/" + JOB_UNIT_PREFIX + id.value() + ".service";
    }

    /// An isolated job's slice, the second member of the run's own subtree (AD5a `own(r)`). MARKED GUESS (G2): the path, beside the job's unit
    /// (nothing creates the slice yet, so no host settles it).
    public String isoCgroup(TicketId id) {
        return parent + "/" + ISO_SLICE_PREFIX + id.value() + ".slice";
    }

    private static Result<String> underQueue(String name) {
        return Verify.ensure(name, stated -> stated.startsWith(UNDER_QUEUE), outsideQueue(name));
    }

    private static Cause outsideQueue(String name) {
        return Causes.cause("The agent's cgroup '" + name + "' is not under " + Cgroups.QUEUE + ": no queue bounds it");
    }
}
