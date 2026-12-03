package org.pragmatica.temper.v2.agent.adapter;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.stream.StreamSupport;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;
import org.pragmatica.temper.v2.agent.seam.HostTree;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The adapter boundary of the directory-listing seam: the JDK directory calls behind `HostTree`, next to `HostAdapters`.
public sealed interface TreeAdapters {
    /// Lists directories under `root`, the host path `/sys/fs/cgroup` being `<root>/sys/fs/cgroup`. Production passes `/`. A path
    /// that leaves the root after normalisation (`/../x`) is refused.
    static HostTree rootedTree(Path root) {
        return rootedTree(root, HostAdapters::attributes);
    }

    /// The attributes of one entry of a listing, read the way `HostAdapters.attributes` reads them (`options` as `Files.readAttributes`
    /// takes them). A test passes its own to make an entry vanish between the listing and the examination, which the host does
    /// not do on request.
    interface Examination {
        Result<BasicFileAttributes> of(Path entry, Fn1<HostError, Throwable> failure, LinkOption... options);
    }

    /// `rootedTree`, examining the entries of a listing as `examination` does.
    static HostTree rootedTree(Path root, Examination examination) {
        return path -> list(root, path, examination);
    }

    private static Result<List<String>> list(Path root, String path, Examination examination) {
        return confined(root, path).flatMap(dir -> names(dir, path, examination));
    }

    private static Result<Path> confined(Path root, String path) {
        var base = root.normalize();
        var target = base.resolve("." + path).normalize();

        return target.startsWith(base)
               ? success(target)
               : HostError.Malformed.malformed("host path", path + " leaves the root").result();
    }

    /// The three-way listing (C-S2-HOSTREAD M2), by listing and classifying how the listing ended; the directory is never probed
    /// first, because a probe answers `false` for a directory it cannot see. Design-out, not absorption: the one failure turned
    /// into another is the JDK's `NoSuchFileException`, the host's own "no such file or directory", which is `Absent` (still a
    /// failure here, a cgroup the agent expects to walk is never quietly empty). Every other `IOException` (access denied,
    /// a file listed as a directory, an entry that cannot be examined) is `Unreadable`.
    private static Result<List<String>> names(Path dir, String path, Examination examination) {
        return Result.lift(listFailure(path),
                           () -> Files.newDirectoryStream(dir))
                     .flatMap(entries -> collected(dir, entries, path, examination));
    }

    /// The listing is made, then the stream is closed, and the listing is the answer unless the close failed.
    private static Result<List<String>> collected(Path dir,
                                                  DirectoryStream<Path> entries,
                                                  String path,
                                                  Examination examination) {
        return closing(entries,
                       path,
                       Result.lift(listFailure(path),
                                   () -> StreamSupport.stream(entries.spliterator(),
                                                              false)
                                                      .toList())
                             .flatMap(found -> directories(dir, found, path, examination)));
    }

    private static Result<List<String>> closing(DirectoryStream<Path> entries,
                                                String path,
                                                Result<List<String>> listed) {
        return Result.lift(listFailure(path), entries::close).flatMap(_ -> listed);
    }

    /// An entry is a directory by its attributes, read (`readAttributes`, a read that can fail), not by `File.isDirectory`, which
    /// answers `false` for an entry it cannot see and would drop it from the listing; the attribute read's failure ends the
    /// listing as `Unreadable` (an entry that vanished is the one exception, `unexamined`).
    private static Result<List<String>> directories(Path dir, List<Path> found, String path, Examination examination) {
        return Result.allOf(found.stream().map(child -> directoryName(dir, child, path, examination)).toList())
                     .map(TreeAdapters::sortedNames)
                     .fold(cause -> entriesUnreadable(path, cause),
                           names -> success(names));
    }

    /// The members of a failed `allOf` are collected into one cause; the listing's failure keeps the one kind the seam promises.
    private static Result<List<String>> entriesUnreadable(String path, Cause cause) {
        return Unreadable.unreadable(path,
                                     "an entry cannot be examined: " + cause.message())
                         .result();
    }

    private static Result<Option<String>> directoryName(Path dir, Path entry, String path, Examination examination) {
        return examination.of(entry,
                              listFailure(path))
                          .fold(cause -> unexamined(entry, path, examination, cause),
                                attributes -> success(named(dir,
                                                            entry,
                                                            attributes.isDirectory())));
    }

    /// An entry that cannot be examined is `Unreadable`, except one that is no longer there: a cgroup removed between the listing and
    /// the examination is not in the directory any more, and is left out (quiet, as the drift walk's vanish is). It is no longer there
    /// only when the entry itself is gone, which a second examination that does not follow links tells from a link whose target is
    /// gone (that one is there, and unexaminable).
    private static Result<Option<String>> unexamined(Path entry, String path, Examination examination, Cause cause) {
        return cause instanceof Absent
               ? examination.of(entry,
                                listFailure(path),
                                LinkOption.NOFOLLOW_LINKS)
                            .fold(probe -> gone(probe),
                                  _ -> entryUnreadable(path, cause))
               : cause.result();
    }

    private static Result<Option<String>> gone(Cause probe) {
        return probe instanceof Absent
               ? success(none())
               : probe.result();
    }

    private static Result<Option<String>> entryUnreadable(String path, Cause cause) {
        return Unreadable.unreadable(path,
                                     "an entry is a link whose target is not there: " + cause.message())
                         .result();
    }

    private static Option<String> named(Path dir, Path entry, boolean directory) {
        return directory
               ? some(dir.relativize(entry).toString())
               : none();
    }

    private static List<String> sortedNames(List<Option<String>> names) {
        return names.stream()
                    .flatMap(Option::stream)
                    .sorted()
                    .toList();
    }

    private static Fn1<HostError, Throwable> listFailure(String path) {
        return thrown -> failure(thrown, path);
    }

    private static HostError failure(Throwable thrown, String path) {
        return thrown instanceof NoSuchFileException
               ? Absent.absent(path)
               : Unreadable.unreadable(path,
                                       Causes.fromThrowable(thrown).message());
    }

    record unused() implements TreeAdapters {}
}
