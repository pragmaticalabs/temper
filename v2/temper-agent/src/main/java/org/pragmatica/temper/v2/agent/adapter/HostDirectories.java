package org.pragmatica.temper.v2.agent.adapter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;

import static org.pragmatica.lang.Result.success;

/// The directory-listing adapter: the JDK file calls behind `HostDirectory`. Confinement to the root is the same rule as
/// `HostAdapters.rootedFiles` (a path that leaves the root after normalisation is refused).
public sealed interface HostDirectories {
    /// Lists directories under `root`, the host path `/sys/fs/cgroup` being `<root>/sys/fs/cgroup`. Production passes `/`.
    static HostDirectory rootedDirectories(Path root) {
        return path -> subdirectories(root, path);
    }

    private static Result<List<String>> subdirectories(Path root, String path) {
        return confined(root, path).flatMap(directory -> listed(directory, path));
    }

    private static Result<Path> confined(Path root, String path) {
        var base = root.normalize();
        var target = base.resolve("." + path).normalize();

        return target.startsWith(base)
               ? success(target)
               : HostError.Malformed.malformed("host path", path + " leaves the root").result();
    }

    private static Result<List<String>> listed(Path directory, String path) {
        return Files.isDirectory(directory)
               ? Result.lift(unreadable(path), () -> names(directory))
               : HostError.Absent.absent(path).result();
    }

    private static List<String> names(Path directory) throws IOException {
        try (var children = Files.list(directory)) {
            return children.filter(Files::isDirectory)
                           .map(child -> child.getFileName().toString())
                           .sorted()
                           .toList();
        }
    }

    private static Fn1<Unreadable, Throwable> unreadable(String path) {
        return thrown -> Unreadable.unreadable(path,
                                               Causes.fromThrowable(thrown).message());
    }

    record unused() implements HostDirectories {}
}
