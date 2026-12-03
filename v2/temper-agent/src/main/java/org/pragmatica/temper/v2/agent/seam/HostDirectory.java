package org.pragmatica.temper.v2.agent.seam;

import java.util.List;

import org.pragmatica.lang.Result;


/// The directory-listing seam: the sub-directories of a host path, by name. `HostFiles` reads one file at a time and cannot
/// list; the window reads every child of the cgroup root (D847-848), so it needs the names. Production roots it at `/`
/// (`HostDirectories.rootedDirectories`); a unit test roots it at a temp directory.
public interface HostDirectory {
    /// The names of the directories directly under the path, sorted. A path that is not a directory is a failure.
    Result<List<String>> subdirectories(String path);
}
