package org.pragmatica.temper.v2.agent.seam;

import java.util.List;

import org.pragmatica.lang.Result;


/// The directory-listing seam: the cgroup tree is read by listing it. `HostFiles` reads one file; this lists the sub-directories
/// of one directory, by the path as the host spells it (`/sys/fs/cgroup/temper.slice`). Production roots it at `/`
/// (`TreeAdapters.rootedTree`); a unit test roots it at the temp directory that holds the fake files.
public interface HostTree {
    /// The names of the directories directly under `path`, sorted; files are not listed. A directory that is not there is a
    /// failure: a cgroup the agent expects to walk is never quietly empty.
    Result<List<String>> children(String path);

    /// The directories under a listed table entry that has no cgroup in it (`HostPath.CGROUP_ROOT`).
    default Result<List<String>> children(HostPath directory) {
        return children(directory.path());
    }

    /// The directories under a listed per-cgroup table entry, for the named cgroup (`HostPath.CGROUP_DIR`).
    default Result<List<String>> children(HostPath directory, String cgroup) {
        return directory.in(cgroup)
                        .flatMap(this::children);
    }
}
