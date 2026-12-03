package org.pragmatica.temper.v2.agent.adapter;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;

import static org.pragmatica.lang.Option.option;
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
               ? listing(directory, path)
               : HostError.Absent.absent(path).result();
    }

    private static Result<List<String>> listing(Path directory, String path) {
        return option(directory.toFile().listFiles(File::isDirectory)).map(HostDirectories::sortedNames)
                     .toResult(Unreadable.unreadable(path, "the directory cannot be listed"));
    }

    private static List<String> sortedNames(File[] directories) {
        return Arrays.stream(directories)
                     .map(File::getName)
                     .sorted()
                     .toList();
    }

    record unused() implements HostDirectories {}
}
