package org.pragmatica.temper.v2.agent.window;

import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;

import static org.pragmatica.lang.Result.success;


/// I-W2 (C-364, scope): `host-oom` is derived only from counters of cgroups whose subtree contains no job unit. This is the ONE place that picks the cgroups `host-oom` is compared against. A cgroup is refused by
/// CONTAINMENT, not by its own name: it is refused when it is, or has anywhere below it, the queue's slice (`temper.slice`), a job unit (`temper-job-<id>.service`) or an isolated job's slice (`temper-iso-<id>.slice`; the
/// names are spelled by `AgentCgroup`). The subtree is walked through the directory seam, at every level the caller picks at, so it is exact on the production layout (the job units sit under `temper.slice`, the containers are
/// leaves) and on any nesting (a sibling that holds a job unit one or two levels down is refused, with the job's own kill in it). The alternative, deriving the refusals from the job units' paths, would need the job units
/// found first, which is the same walk. A directory that is gone by the time it is listed holds no job unit, and its counter is dropped by the caller's read as well (design-out: nothing is read from it). The cgroup that
/// holds the docker unit (`holder`) holds the job units too (they are units of the same user manager), so its own hierarchical counter is never read: only its children are, through `picked`. A kill that shows in a
/// job-holding counter is the job's own whatever else it also is; a verdict that read it would seal an own kill as `host-oom` (#364 A, probe `ieqssk3bge2o`). The global counter `V` (`/proc/vmstat` `oom_kill`) is not a comparison counter: it counts the job units' kills too. It stays ONLY for `none` versus `other` (`WindowTable.nothingKilled`, which is what makes a container whose cgroup is gone read `other`, not `none`); `host-oom` never reads it (pinned by `WindowInvariantsArchTest`).
public sealed interface ComparisonCgroups {
    /// The counters of cgroups read as candidates, children of one level, before the picker has seen them. The reader cannot hand them on as comparison counters: the only way out of this type is `read`, which `ComparisonCgroups` alone calls
    /// (`WindowInvariantsArchTest`), so a comparison root that skips the picker does not compile or goes red there.
    record Candidates(Map<String, EventCounts> read) {
        public static Candidates candidates(Map<String, EventCounts> read) {
            return new Candidates(read);
        }
    }

    /// The counters of the candidates whose subtree holds no job unit, for the children of `level` (`""` for the cgroup root).
    static Result<Map<String, EventCounts>> picked(HostDirectory directories, String level, Candidates candidates) {
        var found = candidates.read();

        return free(directories,
                    level,
                    List.copyOf(found.keySet())).map(kept -> found.entrySet()
                                                                  .stream()
                                                                  .filter(entry -> kept.contains(entry.getKey()))
                                                                  .collect(Collectors.toMap(Entry::getKey,
                                                                                            Entry::getValue)));
    }

    private static Result<List<String>> free(HostDirectory directories, String level, List<String> candidates) {
        return Result.allOf(candidates.stream()
                                      .map(candidate -> holdsJobUnit(directories, level + "/" + candidate))
                                      .toList()).map(holds -> kept(candidates, holds));
    }

    /// The cgroup that holds the docker unit, as `HostText.holdingGroup` says it. It is NOT a comparison cgroup (it holds the job units): it is where the comparison cgroups are looked for.
    static Result<String> holder(String dockerControlGroup) {
        return HostText.holdingGroup(dockerControlGroup);
    }

    /// Whether the cgroup (a path from the root, leading slash) is, or has below it, the queue's slice, a job unit or an iso slice.
    static Result<Boolean> holdsJobUnit(HostDirectory directories, String cgroup) {
        return named(cgroup)
               ? success(true)
               : directories.subdirectories(HostPath.cgroupRoot() + cgroup)
                            .fold(cause -> goneOrFailed(cause),
                                  names -> anyBelow(directories, cgroup, names));
    }

    private static Result<Boolean> goneOrFailed(Cause cause) {
        return cause instanceof HostError.Absent
               ? success(false)
               : cause.result();
    }

    private static Result<Boolean> anyBelow(HostDirectory directories, String cgroup, List<String> names) {
        return Result.allOf(names.stream().map(name -> holdsJobUnit(directories, cgroup + "/" + name)).toList()).map(holds -> holds.contains(true));
    }

    private static List<String> kept(List<String> candidates, List<Boolean> holds) {
        return IntStream.range(0,
                               candidates.size())
                        .filter(index -> !holds.get(index))
                        .mapToObj(candidates::get)
                        .toList();
    }

    /// The path's own last name is the queue's slice, a job unit or an iso slice.
    static boolean named(String cgroup) {
        var name = cgroup.substring(cgroup.lastIndexOf('/') + 1);

        return name.equals(Cgroups.QUEUE) || name.startsWith(AgentCgroup.JOB_UNIT_PREFIX) || name.startsWith(AgentCgroup.ISO_SLICE_PREFIX);
    }

    record unused() implements ComparisonCgroups {}
}
