package org.pragmatica.temper.v2.agent.seam;

import java.time.Instant;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The directory-listing seam: the sub-directories of a host path, by name. `HostFiles` reads one file at a time and cannot
/// list; the window reads every child of the cgroup root (D847-848), so it needs the names. Production roots it at `/`
/// (`HostDirectories.rootedDirectories`); a unit test roots it at a temp directory.
public interface HostDirectory {
    /// The names of the directories directly under the path, sorted. Three-way like `HostFiles.find` (C-S2-HOSTREAD M2): a path
    /// the host answers no such directory for is a failure `HostError.Absent`; every other way the listing can end (a directory
    /// that cannot be seen or entered, a path that is not a directory) is `HostError.Unreadable`, never absent.
    Result<List<String>> subdirectories(String path);

    /// A directory under the path with the time it was last modified: the directory's own entries changed (a file created, removed or renamed in it). `none` when the listing cannot say.
    record Entry(String name, Option<Instant> modified) {}

    /// The same listing with each directory's modification time, read with the attributes the listing already reads. A host that cannot say the time lists every directory with `none`.
    default Result<List<Entry>> entries(String path) {
        return subdirectories(path).map(names -> names.stream()
                                                      .map(name -> new Entry(name,
                                                                             Option.none()))
                                                      .toList());
    }
}
