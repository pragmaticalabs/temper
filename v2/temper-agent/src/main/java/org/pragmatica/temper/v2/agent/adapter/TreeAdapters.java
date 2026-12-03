package org.pragmatica.temper.v2.agent.adapter;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;
import org.pragmatica.temper.v2.agent.seam.HostTree;

import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Result.success;


/// The adapter boundary of the directory-listing seam: the JDK directory calls behind `HostTree`, next to `HostAdapters`.
public sealed interface TreeAdapters {
    /// Lists directories under `root`, the host path `/sys/fs/cgroup` being `<root>/sys/fs/cgroup`. Production passes `/`. A path
    /// that leaves the root after normalisation (`/../x`) is refused.
    static HostTree rootedTree(Path root) {
        return path -> list(root, path);
    }

    private static Result<List<String>> list(Path root, String path) {
        return confined(root, path).flatMap(dir -> names(dir, path));
    }

    private static Result<Path> confined(Path root, String path) {
        var base = root.normalize();
        var target = base.resolve("." + path).normalize();

        return target.startsWith(base)
               ? success(target)
               : HostError.Malformed.malformed("host path", path + " leaves the root").result();
    }

    private static Result<List<String>> names(Path dir, String path) {
        return Files.isDirectory(dir)
               ? listed(dir, path)
               : HostError.Absent.absent(path).result();
    }

    /// `listFiles` answers null when the directory cannot be listed: that is an unreadable directory, not an empty one.
    private static Result<List<String>> listed(Path dir, String path) {
        return option(dir.toFile().listFiles(File::isDirectory)).map(directories -> sortedNames(dir, directories))
                     .toResult(Unreadable.unreadable(path, "the directory cannot be listed"));
    }

    private static List<String> sortedNames(Path dir, File[] directories) {
        return Arrays.stream(directories)
                     .map(directory -> dir.relativize(directory.toPath())
                                          .toString())
                     .sorted()
                     .toList();
    }

    record unused() implements TreeAdapters {}
}
