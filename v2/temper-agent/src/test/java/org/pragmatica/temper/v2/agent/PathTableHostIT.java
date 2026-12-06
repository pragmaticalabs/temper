package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.adapter.TreeAdapters;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.seam.HostTree;

import org.pragmatica.temper.v2.agent.seam.HostPathFlags;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// H-host group (WP12c), compile only until c10: reads every path of the `HostPath` table on the machine it runs on, through
/// the production adapter rooted at `/`. A path that cannot be read, or is absent where the design requires it, fails. Named
/// `*IT` so surefire never picks it up with the unit suite; run it on a host by `-Dtest=PathTableHostIT`.
///
/// Every file that is there is also read against its grammar. Required: every entry but the ZFS ones; the ZFS ones are required exactly when the host has the module (its
/// `zfs_arc_max` is there), and then both are, so a wrong `arcstats` path fails on a ZFS host.
class PathTableHostIT {
    private static final List<String> SLICES = List.of(Cgroups.QUEUE, Cgroups.LOGIN, Cgroups.STANDING);

    @Test
    void everyPathOfTheTableIsReadOnThisHost() {
        var files = HostAdapters.rootedFiles(Path.of("/"));
        var zfs = present(files, HostPath.ARC_MAX.path());
        var problems = new ArrayList<String>();

        var tree = TreeAdapters.rootedTree(Path.of("/"));

        for (var entry : HostPath.values()) {
            for (var path : paths(entry)) {
                problems.addAll(HostPathFlags.listed(entry)
                                ? listing(tree, path)
                                : HostPathFlags.program(entry)
                                  ? presence(files, path)
                                  : problem(files, entry, path, !HostPathFlags.zfsOnly(entry) || zfs));
            }
        }

        assertThat(problems).isEmpty();
    }

    /// The cgroup root is listed, not read: it must list on this host and hold children, or the window has nothing to read.
    @Test
    void theCgroupRootListsOnThisHost() {
        var listed = HostDirectories.rootedDirectories(Path.of("/")).subdirectories(HostPath.cgroupRoot());

        String outcome = listed.fold(cause -> cause.message(), names -> "listed");

        assertThat(listed.isSuccess()).as(outcome).isTrue();
        assertThat(listed.unwrap()).isNotEmpty();
    }

    /// A per-process entry is read for this process; a listed entry is a directory that must list.
    private static List<String> paths(HostPath entry) {
        return HostPathFlags.perPid(entry)
               ? List.of(entry.of(ProcessHandle.current().pid()))
               : HostPathFlags.perCgroup(entry)
                 ? cgroups(entry).stream().map(cgroup -> entry.in(cgroup).unwrap()).toList()
                 : List.of(entry.path());
    }

    /// A program is asked about, not read: it may be absent (the fence by absence is a design answer, `atq` absent), but never unreadable.
    private static List<String> presence(HostFiles files, String path) {
        return files.present(path).fold(cause -> List.of(path + ": " + cause.message()), _ -> List.of());
    }

    private static List<String> listing(HostTree tree, String path) {
        return tree.children(path).fold(cause -> List.of(path + ": " + cause.message()), _ -> List.of());
    }

    /// `memory.max` is the queue's cap and `memory.events.local` is the queue's own; every other per-cgroup entry is read for
    /// the three slices.
    private static List<String> cgroups(HostPath entry) {
        return entry == HostPath.CGROUP_MEMORY_MAX || entry == HostPath.CGROUP_MEMORY_EVENTS_LOCAL
               ? List.of(Cgroups.QUEUE)
               : SLICES;
    }

    private static boolean present(HostFiles files, String path) {
        return files.find(path)
                    .fold(_ -> false,
                          text -> text.isPresent());
    }

    private static List<String> problem(HostFiles files, HostPath entry, String path, boolean required) {
        return files.find(path)
                    .fold(cause -> List.of(path + ": " + cause.message()),
                          text -> absentWhereRequired(entry, path, text, required));
    }

    /// A file that is there is read against its grammar (C-S2-PARSE): the grammar is what the kernel writes on this host, or
    /// the entry is wrong. The seven-column first line of `arcstats` is settled here on a ZFS host.
    private static List<String> absentWhereRequired(HostPath entry, String path, Option<String> text, boolean required) {
        return text.fold(() -> required
                               ? List.of(path + ": absent")
                               : List.<String> of(),
                         content -> entry.grammar() == Grammar.NO_TEXT
                                    ? List.<String> of()
                                    : HostText.table(entry.grammar(), content)
                                              .fold(cause -> List.of(path + ": " + cause.message()),
                                                    _ -> List.<String> of()));
    }
}
