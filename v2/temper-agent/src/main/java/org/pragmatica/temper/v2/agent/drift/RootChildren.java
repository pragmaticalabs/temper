package org.pragmatica.temper.v2.agent.drift;

import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.seam.HostTree;

import static org.pragmatica.lang.Result.success;


/// D677-679: the root cgroup's children that hold a process in their subtree or more than 64 MiB pinned (the eight empty mount
/// units are not children for this check), against the three slices and `init.scope`; and `memory.oom.group` = 0 in every
/// cgroup of the subtree of each such child.
///
/// Marked guesses (facts GAP-2, GAP-3): `init.scope` is expected (D673 puts it outside the three, and it holds PID 1);
/// "holds a process in its subtree" is `cgroup.events populated 1`; "more than 64 MiB" is strictly more. A child that vanished
/// between the listing and the read holds nothing (`Absence.quiet`).
sealed interface RootChildren {
    long PINNED_BOUND = 64L * 1024L * 1024L;
    Set<String> EXPECTED = Set.of(Cgroups.QUEUE, Cgroups.LOGIN, Cgroups.STANDING, "init.scope");

    static Result<List<String>> differences(HostFiles files, HostTree tree) {
        return tree.children(HostPath.CGROUP_ROOT)
                   .flatMap(names -> holders(files, names))
                   .flatMap(holders -> checked(files, tree, holders));
    }

    private static Result<List<String>> checked(HostFiles files, HostTree tree, List<String> holders) {
        return OomGroups.walkAll(files, tree, holders).map(oom -> Differences.concat(unexpected(holders), oom));
    }

    private static Result<List<String>> holders(HostFiles files, List<String> names) {
        return Result.allOf(names.stream().map(name -> holding(files, name)).toList()).map(Differences::flatten);
    }

    /// The child's name when it holds a process or more than the bound pinned; no element when it does not.
    private static Result<List<String>> holding(HostFiles files, String name) {
        return holds(files, name).map(held -> Differences.unless(!held, name));
    }

    /// A process in the subtree, else more than the bound pinned.
    private static Result<Boolean> holds(HostFiles files, String name) {
        return populated(files, name).flatMap(held -> held(files, name, held));
    }

    private static Result<Boolean> held(HostFiles files, String name, boolean populated) {
        return populated
               ? success(true)
               : pinnedOver(files, name);
    }

    private static Result<Boolean> populated(HostFiles files, String name) {
        return Absence.quiet(HostText.read(files, HostPath.CGROUP_EVENTS, name)
                                     .flatMap(table -> table.plain("populated"))
                                     .map(populated -> populated == 1),
                             false);
    }

    private static Result<Boolean> pinnedOver(HostFiles files, String name) {
        return Absence.quiet(Cgroups.cgroups(files).pinned(name).map(pinned -> pinned > PINNED_BOUND),
                             false);
    }

    private static List<String> unexpected(List<String> holders) {
        return holders.stream()
                      .filter(name -> !EXPECTED.contains(name))
                      .map(name -> "root cgroup child " + name
                                  + " holds a process or more than 64 MiB and is not in the terms")
                      .toList();
    }

    record unused() implements RootChildren {}
}
