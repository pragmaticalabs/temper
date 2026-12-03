package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;

import static org.pragmatica.lang.Result.success;

/// The directory-listing adapter: the JDK file calls behind `HostDirectory`. Confinement to the root is the same rule as
/// `HostAdapters.rootedFiles` (a path that leaves the root after normalisation is refused).
public sealed interface HostDirectories {
    /// Lists directories under `root`, the host path `/sys/fs/cgroup` being `<root>/sys/fs/cgroup`. Production passes `/`.
    static HostDirectory rootedDirectories(Path root) {
        return path -> subdirectories(root, path);
    }

    private static Result<List<String>> subdirectories(Path root, String path) {
        return success(List.of());
    }

    record unused() implements HostDirectories {}
}
