package org.pragmatica.temper.v2.agent.window;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostText;


/// I-W2 (C-364, scope): `host-oom` is derived only from counters of cgroups that contain no job unit. This is the ONE place that picks the cgroups `host-oom` is compared against, and the one that refuses a cgroup that
/// holds a job unit. Two kinds are refused: the queue's slice (`temper.slice`, a root child that holds every job unit) and a job unit or an isolated job's slice (`temper-job-<id>.service`, `temper-iso-<id>.slice`, named by
/// `AgentCgroup`, which also spells them). The cgroup that holds the docker unit (`holder`) holds the job units too (they are units of the same user manager), so its own hierarchical counter is never read: only its
/// children are, through `picked`. A kill that shows in a job-holding counter is the job's own whatever else it also is; a verdict that read it would seal an own kill as `host-oom` (#364 A, probe `ieqssk3bge2o`).
public sealed interface ComparisonCgroups {
    /// The candidates that hold no job unit, in their order. A candidate is a cgroup name or a path of names.
    static List<String> picked(List<String> candidates) {
        return candidates.stream()
                         .filter(candidate -> !holdsJobUnit(candidate))
                         .toList();
    }

    /// The cgroup that holds the docker unit, as `HostText.holdingGroup` says it. It is NOT a comparison cgroup (it holds the job units): it is where the comparison cgroups are looked for.
    static Result<String> holder(String dockerControlGroup) {
        return HostText.holdingGroup(dockerControlGroup);
    }

    /// Whether the cgroup is the queue's slice or a job unit or iso slice of a run.
    static boolean holdsJobUnit(String cgroup) {
        return isQueue(cgroup) || inside(cgroup, AgentCgroup.JOB_UNIT_PREFIX) || inside(cgroup,
                                                                                        AgentCgroup.ISO_SLICE_PREFIX);
    }

    private static boolean isQueue(String cgroup) {
        return cgroup.equals(Cgroups.QUEUE) || cgroup.endsWith("/" + Cgroups.QUEUE);
    }

    /// A name on the path starts with the prefix: the cgroup is a job unit or iso slice, or inside one.
    private static boolean inside(String cgroup, String prefix) {
        return cgroup.startsWith(prefix) || cgroup.contains("/" + prefix);
    }

    record unused() implements ComparisonCgroups {}
}
