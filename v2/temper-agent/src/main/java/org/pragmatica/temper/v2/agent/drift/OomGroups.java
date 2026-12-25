package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.seam.HostTree;

import static org.pragmatica.lang.Result.success;


/// D678-680 (IK's one-victim premise, R4-9): `memory.oom.group` = 0 in a cgroup and in every cgroup under it. The terms record
/// no exception, so a 1 anywhere is drift. A cgroup with no `memory.oom.group` file has no memory controller, so no group kill
/// can start there: quiet (facts GAP-5); so is a cgroup that vanished while the walk was under it (`Absence.quiet`).
/// Not walked: the scopes in `temper-git.slice`, which the agent makes itself, one for each git command, to be killed as a whole
/// (`ScopedGit`, `OOMPolicy=kill`, temper#609). The slice's own value is walked.
sealed interface OomGroups {
    static Result<List<String>> walkAll(HostFiles files, HostTree tree, List<String> cgroups) {
        return Result.allOf(cgroups.stream().map(cgroup -> walk(files, tree, cgroup)).toList()).map(Differences::flatten);
    }

    private static Result<List<String>> walk(HostFiles files, HostTree tree, String cgroup) {
        return Result.all(own(files, cgroup), below(files, tree, cgroup)).map(Differences::concat);
    }

    private static Result<List<String>> own(HostFiles files, String cgroup) {
        return HostText.find(files, HostPath.CGROUP_OOM_GROUP, cgroup).flatMap(found -> oomGroup(cgroup, found));
    }

    private static Result<List<String>> oomGroup(String cgroup, Option<HostTable> found) {
        return found.fold(() -> success(List.<String> of()), table -> differences(cgroup, table));
    }

    private static Result<List<String>> differences(String cgroup, HostTable table) {
        return table.number()
                    .map(value -> Differences.unless(value == 0,
                                                     cgroup + " memory.oom.group is " + value + ", the terms say 0"));
    }

    private static Result<List<String>> below(HostFiles files, HostTree tree, String cgroup) {
        return Absence.quiet(tree.children(HostPath.CGROUP_DIR, cgroup),
                             List.<String> of())
                      .flatMap(names -> walkEach(files, tree, cgroup, names));
    }

    private static Result<List<String>> walkEach(HostFiles files, HostTree tree, String cgroup, List<String> names) {
        return Result.allOf(names.stream()
                                 .filter(name -> !ownGit(cgroup, name))
                                 .map(name -> walk(files, tree, cgroup + "/" + name))
                                 .toList()).map(Differences::flatten);
    }

    private static boolean ownGit(String cgroup, String name) {
        return cgroup.endsWith("/temper-git.slice") && name.endsWith(".scope");
    }

    record unused() implements OomGroups {}
}
