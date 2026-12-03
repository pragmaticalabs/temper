package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// H-host group (WP12c), compile only until c10: reads every path of the `HostPath` table on the machine it runs on, through
/// the production adapter rooted at `/`. A path that cannot be read, or is absent where the design requires it, fails. Named
/// `*IT` so surefire never picks it up with the unit suite; run it on a host by `-Dtest=PathTableHostIT`.
///
/// Required: every entry but the ZFS ones; the ZFS ones are required exactly when the host has the module (its
/// `zfs_arc_max` is there), and then both are, so a wrong `arcstats` path fails on a ZFS host.
class PathTableHostIT {
    private static final List<String> SLICES = List.of(Cgroups.QUEUE, Cgroups.LOGIN, Cgroups.STANDING);

    @Test
    void everyPathOfTheTableIsReadOnThisHost() {
        var files = HostAdapters.rootedFiles(Path.of("/"));
        var zfs = present(files, HostPath.ARC_MAX.path());
        var problems = new ArrayList<String>();

        for (var entry : HostPath.values()) {
            for (var path : paths(entry)) {
                problems.addAll(problem(files, path, !entry.zfsOnly() || zfs));
            }
        }
        assertThat(problems).isEmpty();
    }

    private static List<String> paths(HostPath entry) {
        return entry.perCgroup()
               ? cgroups(entry).stream().map(entry::in).toList()
               : List.of(entry.path());
    }

    /// `memory.max` is the queue's cap; `memory.current` and `memory.stat` are read for the three slices.
    private static List<String> cgroups(HostPath entry) {
        return entry == HostPath.CGROUP_MEMORY_MAX
               ? List.of(Cgroups.QUEUE)
               : SLICES;
    }

    private static boolean present(HostFiles files, String path) {
        return files.find(path).fold(_ -> false, text -> text.isPresent());
    }

    private static List<String> problem(HostFiles files, String path, boolean required) {
        return files.find(path)
                    .fold(cause -> List.of(path + ": " + cause.message()),
                          text -> absentWhereRequired(path, text, required));
    }

    private static List<String> absentWhereRequired(String path, Option<String> text, boolean required) {
        return required && text.isEmpty()
               ? List.of(path + ": absent")
               : List.of();
    }
}
