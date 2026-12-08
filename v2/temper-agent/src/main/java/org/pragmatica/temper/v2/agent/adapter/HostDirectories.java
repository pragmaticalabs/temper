package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The directory-listing adapter: the JDK file calls behind `HostDirectory`. Confinement to the root is the same rule as
/// `HostAdapters.rootedFiles` (a path that leaves the root after normalisation is refused).
public sealed interface HostDirectories {
    /// Lists directories under `root`, the host path `/sys/fs/cgroup` being `<root>/sys/fs/cgroup`. Production passes `/`.
    static HostDirectory rootedDirectories(Path root) {
        return new HostDirectory() {
            @Override
            public Result<List<String>> subdirectories(String path) {
                return entries(path).map(found -> found.stream()
                                                       .map(Entry::name)
                                                       .toList());
            }

            @Override
            public Result<List<Entry>> entries(String path) {
                return confined(root, path).flatMap(directory -> listed(directory, path));
            }
        };
    }

    private static Result<Path> confined(Path root, String path) {
        var base = root.normalize();
        var target = base.resolve("." + path).normalize();

        return target.startsWith(base)
               ? success(target)
               : HostError.Malformed.malformed("host path", path + " leaves the root").result();
    }

    /// The three-way listing (C-S2-HOSTREAD M2), by listing and classifying how it ended; the directory is never probed first,
    /// because a probe answers `false` for a directory it cannot see. Only the JDK's `NoSuchFileException` is `Absent`; every
    /// other `IOException` (`AccessDeniedException` under a directory that cannot be entered, a file listed as a directory)
    /// is `Unreadable`. `HostDirectoriesTest` pins both sides.
    private static Result<List<HostDirectory.Entry>> listed(Path directory, String path) {
        return Result.lift(failure(path),
                           () -> drained(Files.list(directory)))
                     .flatMap(children -> classified(children, path))
                     .map(HostDirectories::sorted);
    }

    /// The listing's children, read to the end and the stream closed (`Stream.close` throws nothing checked).
    private static List<Path> drained(Stream<Path> children) {
        try (children) {
            return children.toList();
        }
    }

    private static Result<List<Option<HostDirectory.Entry>>> classified(List<Path> children, String path) {
        return Result.allOf(children.stream().map(child -> named(child, path)).toList());
    }

    private static Fn1<HostError, Throwable> failure(String path) {
        return thrown -> failure(thrown, path);
    }

    private static HostError failure(Throwable thrown, String path) {
        return thrown instanceof NoSuchFileException
               ? Absent.absent(path)
               : Unreadable.unreadable(path,
                                       Causes.fromThrowable(thrown).message());
    }

    /// The child's name when it is a directory, else `none`. Design-out: a child that is gone by the time it is read is a
    /// cgroup removed between the listing and the read, which the host proved absent (`NoSuchFileException`), so it is not
    /// listed. Any other failure to read a child fails the listing.
    private static Result<Option<HostDirectory.Entry>> named(Path child, String path) {
        var name = child.getFileName().toString();
        var childPath = path + "/" + name;

        return HostAdapters.attributes(child, failure(childPath)).fold(HostDirectories::absentIsNotListed,
                                                                       attributes -> success(directoryEntry(attributes,
                                                                                                            name)));
    }

    private static Result<Option<HostDirectory.Entry>> absentIsNotListed(Cause cause) {
        return cause instanceof Absent
               ? success(none())
               : cause.result();
    }

    /// The attributes were read three-way above, so this is not an existence probe: a directory that could not be seen never
    /// reaches here. The method reference is the read of the kind, not a probe of the path.
    private static Option<HostDirectory.Entry> directoryEntry(BasicFileAttributes attributes, String name) {
        return option(attributes).filter(BasicFileAttributes::isDirectory)
                     .map(read -> new HostDirectory.Entry(name,
                                                          some(read.lastModifiedTime().toInstant())));
    }

    private static List<HostDirectory.Entry> sorted(List<Option<HostDirectory.Entry>> entries) {
        return entries.stream()
                      .flatMap(Option::stream)
                      .sorted(Comparator.comparing(HostDirectory.Entry::name))
                      .toList();
    }

    record unused() implements HostDirectories {}
}
