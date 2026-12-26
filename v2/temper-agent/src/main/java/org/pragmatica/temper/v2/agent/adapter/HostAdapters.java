package org.pragmatica.temper.v2.agent.adapter;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Functions.ThrowingFn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.Environment;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostError.NotRun;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The one adapter boundary of the agent: the JDK file, statfs and process calls behind the seams. Everything above it
/// takes a seam and returns a `Result`.
public sealed interface HostAdapters {
    /// Reads files under `root`, the host path `/proc/meminfo` being `<root>/proc/meminfo`. Production passes `/`. A path
    /// that leaves the root after normalisation (`/../x`) is refused.
    static HostFiles rootedFiles(Path root) {
        return Rooted.rooted(root);
    }

    /// The usable bytes of the filesystem holding the path (`FileStore.getUsableSpace`, statfs's `f_bavail`).
    static DiskProbe fileStoreDisk() {
        return fileStoreDisk(Files::getFileStore);
    }

    /// The same read over the given lookup of the filesystem holding a path: the seam a test fills with a statfs-shaped
    /// store whose usable, total and unallocated bytes differ, so the figure that is read is the one the disk guard needs
    /// (the bytes an unprivileged job can still write, not the filesystem's size).
    static DiskProbe fileStoreDisk(ThrowingFn1<FileStore, Path> stores) {
        return FileStores.fileStores(stores);
    }

    /// The plain runner with a deadline: standard error and output go to one file the call reads once the process has ended, so
    /// a grandchild that keeps a pipe open cannot hold the read past the deadline. Past `limit` the process and everything under it
    /// is killed (a descendant started after the snapshot is not reached: a unit's own `KillMode` is what bounds a job, this
    /// bounds the `systemctl` and `docker` calls) and the call is a failure that names the command, never a partial output.
    static CommandRunner boundedRunner(Duration limit) {
        return new CommandRunner() {
            @Override
            public Result<CommandOutput> run(List<String> argv) {
                return run(argv,
                           Environment.added(Map.of()));
            }

            @Override
            public Result<CommandOutput> run(List<String> argv, Environment environment) {
                return Result.lift(notRun(argv),
                                   () -> Files.createTempFile("temper-command", ".out"))
                             .flatMap(file -> released(file,
                                                       bounded(argv, environment, limit, file),
                                                       argv));
            }
        };
    }

    /// A started process working in `directory`, its output (stderr too) appended to `log`, with a stdin pipe the caller holds: the one
    /// place a mutant's build is spawned (`ProcessBuilder` is named by the access gate to this file only).
    static Result<Process> spawn(List<String> argv, Path directory, Path log) {
        return Result.lift(Causes::fromThrowable,
                           () -> new ProcessBuilder(argv).directory(directory.toFile())
                                                         .redirectErrorStream(true)
                                                         .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()))
                                                         .start());
    }

    private static Result<CommandOutput> bounded(List<String> argv,
                                                 Environment environment,
                                                 Duration limit,
                                                 Path file) {
        return Result.lift(notRun(argv),
                           () -> builder(argv, environment).redirectErrorStream(true)
                                        .redirectOutput(file.toFile())
                                        .start())
                     .flatMap(process -> exitWithin(process, argv, limit))
                     .flatMap(exit -> streamed(file,
                                               notRun(argv)).flatMap(content -> decoded(content,
                                                                                        notRun(argv)))
                                              .map(text -> CommandOutput.commandOutput(exit, text)));
    }

    /// The process under the environment given: the child's variables are set on the builder, nowhere else.
    private static ProcessBuilder builder(List<String> argv, Environment environment) {
        var builder = new ProcessBuilder(argv);
        var child = environment.over(builder.environment());

        builder.environment().clear();
        builder.environment().putAll(child);

        return builder;
    }

    private static Result<Integer> exitWithin(Process process, List<String> argv, Duration limit) {
        return Result.lift(notRun(argv),
                           (ThrowingFn0<Boolean>)() -> process.waitFor(limit.toMillis(),
                                                                       TimeUnit.MILLISECONDS))
                     .fold(cause -> interrupted(process, cause),
                           exited -> afterWait(exited, process, argv, limit));
    }

    private static Result<Integer> afterWait(boolean exited, Process process, List<String> argv, Duration limit) {
        return exited
               ? success(process.exitValue())
               : expired(process, argv, limit);
    }

    /// The caller that waits was interrupted (its preparation was cancelled): the process and everything under it is killed, as at the deadline, and the call is the failure.
    private static Result<Integer> interrupted(Process process, Cause cause) {
        killed(process);

        return cause.result();
    }

    private static Process killed(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);

        return process.destroyForcibly();
    }

    private static Result<Integer> expired(Process process, List<String> argv, Duration limit) {
        killed(process);

        return Result.lift(notRun(argv), (ThrowingFn0<Integer>) process::waitFor).flatMap(_ -> NotRun.notRun(String.join(" ",
                                                                                                                         argv),
                                                                                                             "exceeded the deadline of " + limit)
                                                                                                     .result());
    }

    /// The command's own answer, after its output file is gone: a file that cannot be removed fails the call, so it is never
    /// left behind unseen.
    private static Result<CommandOutput> released(Path file, Result<CommandOutput> answer, List<String> argv) {
        return Result.lift(notRun(argv),
                           () -> Files.deleteIfExists(file))
                     .flatMap(_ -> answer);
    }

    /// The three-way text read of a file below `root` (`/a/b` is `<root>/a/b`; a path that leaves the root is refused), the read `rootedFiles(root).find`
    /// makes, for an adapter that reads a file of its own (a workspace file, a job file, a cgroup control file) and holds no `HostFiles`.
    static Result<Option<String>> findIn(Path root, String path) {
        return find(root, path);
    }

    /// The three-way text read of ONE file by an open that does not follow a link in its last name (a symlink there is `Unreadable`,
    /// never read), for a caller that has already confined the file's real parent (`WorkspaceFiles`).
    static Result<Option<String>> findNoFollow(Path file, String path) {
        return decodedNoFollow(file, readFailure(path)).fold(HostAdapters::absentIsAnAnswer, text -> success(some(text)));
    }

    private static Result<String> decodedNoFollow(Path file, Fn1<HostError, Throwable> failure) {
        return streamed(file, failure, LinkOption.NOFOLLOW_LINKS).flatMap(content -> decoded(content, failure));
    }

    /// The text of the bytes, strict UTF-8 (a malformed byte is the read's failure, as `Files.readString` made it).
    private static Result<String> decoded(byte[] content, Fn1<? extends Cause, ? super Throwable> failure) {
        return Result.lift(failure,
                           (ThrowingFn0<String>)() -> StandardCharsets.UTF_8.newDecoder()
                                                                            .decode(ByteBuffer.wrap(content))
                                                                            .toString());
    }

    private static Result<Option<String>> find(Path root, String path) {
        return confined(root, path).flatMap(file -> readIfPresent(file, path));
    }

    private static Result<Boolean> present(Path root, String path) {
        return confined(root, path).flatMap(file -> presence(file, path));
    }

    /// The three-way presence read, by reading the file's attributes and classifying how the read ended (never a file-existence probe,
    /// which answers `false` for a file it cannot see): `NoSuchFileException` is `false`, any other `IOException` is `Unreadable`.
    static Result<Boolean> presence(Path file, String path, LinkOption... options) {
        return attributes(file, readFailure(path), options).fold(HostAdapters::absentIsNotThere, _ -> success(true));
    }

    /// The attributes of a path, by a read that can fail (never a file-existence probe, which answers `false` for a path it cannot
    /// see): the one place the agent stats a path, for `presence` and for the directory listing of `TreeAdapters`, which is why
    /// the stat sits here, in the adapter file the access gate names, and not in the tree adapter.
    static Result<BasicFileAttributes> attributes(Path path,
                                                  Fn1<? extends Cause, ? super Throwable> failure,
                                                  LinkOption... options) {
        return Result.lift(failure, () -> Files.readAttributes(path, BasicFileAttributes.class, options));
    }

    private static Result<Boolean> absentIsNotThere(Cause cause) {
        return cause instanceof Absent
               ? success(false)
               : cause.result();
    }

    private static Result<Path> confined(Path root, String path) {
        var base = root.normalize();
        var target = base.resolve("." + path).normalize();

        return target.startsWith(base)
               ? success(target)
               : HostError.Malformed.malformed("host path", path + " leaves the root").result();
    }

    /// The three-way read (C-S2-HOSTREAD M2), by reading and classifying how the read ended; the file is never probed first,
    /// because a probe answers `false` for a file it cannot see. Design-out, not absorption: the one failure turned into
    /// a value is the JDK's `NoSuchFileException`, the host's own "no such file or directory" (a missing parent included),
    /// which is `none`. Every other `IOException` (`AccessDeniedException` under a directory that cannot be entered, a
    /// directory read as a file, an I/O error) stays `Unreadable`. `HostReadThreeWayTest` pins both sides.
    private static Result<Option<String>> readIfPresent(Path file, String path) {
        return streamed(file,
                        readFailure(path)).flatMap(content -> decoded(content,
                                                                      readFailure(path)))
                       .fold(HostAdapters::absentIsAnAnswer,
                             text -> success(some(text)));
    }

    /// The attributes of a path, by a read that can fail (never a file-existence probe, which answers `false` for a path it cannot
    /// see): the one place the agent stats a path, for the directory listing of `HostDirectories`, which is why the stat sits
    /// here, in the adapter file the access gate names (`Files.read*` is refused anywhere else outside the seam).
    static Result<BasicFileAttributes> attributes(Path path, Fn1<HostError, Throwable> failure) {
        return Result.lift(failure, () -> Files.readAttributes(path, BasicFileAttributes.class));
    }

    /// The bytes of a file as written, by a read that can fail, with the caller's own failure: the file's bytes as they are, never
    /// decoded. For a caller that has proven the file present through `HostFiles.present` (the archive's parts, whose sha256 is over
    /// the bytes, not a decoded text) and for the agent's own sealed record read back to be forced again. It sits here, beside
    /// `attributes`, because `Files.read*` is refused anywhere else outside the seam (the access gate names this adapter file).
    static Result<byte[]> bytes(Path file, Fn1<Cause, Throwable> failure) {
        return streamed(file, failure);
    }

    /// The bytes of a file appended to the target stream, by an open that does not follow a link in its last name: the file streams
    /// through and is never held whole (the archive's `log-tail.txt` is the whole build log).
    static Result<Unit> appendedNoFollow(Path file, OutputStream target, Fn1<Cause, Throwable> failure) {
        return openedNoFollow(file, failure).flatMap(input -> closedAfter(input,
                                                                          Result.lift(failure,
                                                                                      () -> input.transferTo(target))
                                                                                .mapToUnit(),
                                                                          failure));
    }

    /// What one bounded pass over a file found: `from`, where the content starts (the caller's function of the file's first `HEAD` bytes), the file's whole size, and whether any needle occurs in it.
    record Scanned(int from, long size, boolean found) {
        static Scanned scanned(int from, long size, boolean found) {
            return new Scanned(from, size, found);
        }
    }

    /// What a file's first bytes are and how long the file is in all.
    record Head(byte[] first, long length) {
        static Head head(byte[] first, long length) {
            return new Head(first, length);
        }
    }

    int HEAD = 64 << 10;
    int CHUNK = 64 << 10;

    /// A file scanned in chunks of `CHUNK` bytes, by an open that does not follow a link in its last name: the file is never held, only its first `HEAD` bytes (handed to `offsetOf` and dropped), one chunk and
    /// the last bytes of the chunk before it, so a needle that straddles two chunks is found.
    static Result<Scanned> scannedNoFollow(Path file,
                                           List<byte[]> needles,
                                           ToIntFunction<byte[]> offsetOf,
                                           Fn1<Cause, Throwable> failure) {
        return openedNoFollow(file, failure).flatMap(input -> closedAfter(input,
                                                                          Result.lift(failure,
                                                                                      (ThrowingFn0<Scanned>)() -> scanning(needles,
                                                                                                                           offsetOf).apply(input)),
                                                                          failure));
    }

    /// The scan as a throwing function of the stream, so the I/O it does stays inside the lift that calls it (no `throws` on a method).
    private static ThrowingFn1<Scanned, InputStream> scanning(List<byte[]> needles, ToIntFunction<byte[]> offsetOf) {
        return input -> {
            var keep = needles.stream()
                              .mapToInt(needle -> needle.length)
                              .max()
                              .orElse(1) - 1;
            var head = input.readNBytes(HEAD);
            var found = containsAny(head, head.length, needles);
            var size = (long) head.length;
            var carry = Arrays.copyOfRange(head, Math.max(0, head.length - keep), head.length);
            var buffer = new byte[CHUNK + keep];
            var from = offsetOf.applyAsInt(head);
            var read = head.length < HEAD
                       ? -1
                       : 0;

            while (read >= 0) {
                System.arraycopy(carry, 0, buffer, 0, carry.length);
                read = input.read(buffer, carry.length, CHUNK);
                if (read > 0) {
                    size += read;
                    found = found || containsAny(buffer, carry.length + read, needles);
                    carry = Arrays.copyOfRange(buffer, Math.max(0, carry.length + read - keep), carry.length + read);
                }
            }

            return Scanned.scanned(from, size, found);
        };
    }

    /// Whether any line of a file satisfies the test, by an open that does not follow a link in its last name (#484): the file streams through in chunks of `CHUNK` bytes and is never held, only the line being read
    /// (at most `limit` bytes). A line longer than `limit` is skipped whole (never matched on a part of it); a trailing `\r` is not part of the line; the last line needs no line end. The bytes are read as ISO-8859-1, so no
    /// byte sequence is malformed and a test over ASCII text sees ASCII exactly.
    static Result<Boolean> anyLineNoFollow(Path file,
                                           int limit,
                                           Predicate<String> test,
                                           Fn1<Cause, Throwable> failure) {
        return anyLineFromNoFollow(file, 0, limit, test, failure);
    }

    /// The same question of the part of the file from byte `skip` on; a file shorter than that is a failure.
    static Result<Boolean> anyLineFromNoFollow(Path file,
                                               long skip,
                                               int limit,
                                               Predicate<String> test,
                                               Fn1<Cause, Throwable> failure) {
        return openedNoFollow(file, failure).flatMap(input -> closedAfter(input,
                                                                          Result.lift(failure,
                                                                                      () -> input.skipNBytes(skip))
                                                                                .flatMap(_ -> Result.lift(failure,
                                                                                                          (ThrowingFn0<Boolean>)() -> lineScanning(limit,
                                                                                                                                                   test).apply(input))),
                                                                          failure));
    }

    /// The line scan as a throwing function of the stream, so the I/O it does stays inside the lift that calls it. `length` is the bytes of the current line held, `-1` while the line in hand is over the limit.
    private static ThrowingFn1<Boolean, InputStream> lineScanning(int limit, Predicate<String> test) {
        return input -> {
            var chunk = new byte[CHUNK];
            var line = new byte[limit];
            var length = 0;
            var found = false;
            var read = input.read(chunk);

            while (read >= 0 && !found) {
                for (var at = 0; at < read && !found; at++) {
                    if (chunk[at] == '\n') {
                        found = lineMatches(line, length, test);
                        length = 0;
                    } else if (length == limit) {
                        length = -1;
                    } else if (length >= 0) {
                        line[length++] = chunk[at];
                    }
                }

                read = input.read(chunk);
            }

            return found || lineMatches(line, length, test);
        };
    }

    private static boolean lineMatches(byte[] line, int length, Predicate<String> test) {
        var end = length > 0 && line[length - 1] == '\r'
                  ? length - 1
                  : length;

        return end > 0 && test.test(new String(line, 0, end, StandardCharsets.ISO_8859_1));
    }

    private static boolean containsAny(byte[] bytes, int length, List<byte[]> needles) {
        return needles.stream()
                      .anyMatch(needle -> indexOf(bytes, length, needle) >= 0);
    }

    private static int indexOf(byte[] bytes, int length, byte[] needle) {
        return IntStream.rangeClosed(0, length - needle.length)
                        .filter(at -> Arrays.equals(bytes, at, at + needle.length, needle, 0, needle.length))
                        .findFirst()
                        .orElse(-1);
    }

    /// The bytes of a file from `skip` on appended to the target stream, by an open that does not follow a link in its last name: the file streams through and is never held.
    static Result<Unit> appendedFromNoFollow(Path file, long skip, OutputStream target, Fn1<Cause, Throwable> failure) {
        return openedNoFollow(file, failure).flatMap(input -> closedAfter(input,
                                                                          Result.lift(failure,
                                                                                      () -> input.skipNBytes(skip))
                                                                                .flatMap(_ -> Result.lift(failure,
                                                                                                          (ThrowingFn0<Long>)() -> input.transferTo(target)))
                                                                                .mapToUnit(),
                                                                          failure));
    }

    /// `count` bytes of a file from `skip` on appended to the target stream, by an open that does not follow a link in its last name; a file that ends before them is a failure.
    static Result<Unit> rangeAppendedNoFollow(Path file,
                                              long skip,
                                              long count,
                                              OutputStream target,
                                              Fn1<Cause, Throwable> failure) {
        return openedNoFollow(file, failure).flatMap(input -> closedAfter(input,
                                                                          Result.lift(failure,
                                                                                      () -> input.skipNBytes(skip))
                                                                                .flatMap(_ -> Result.lift(failure,
                                                                                                          (ThrowingFn0<Long>)() -> copying(count,
                                                                                                                                           target).apply(input)))
                                                                                .mapToUnit(),
                                                                          failure));
    }

    /// The bounded copy as a throwing function of the stream, so the I/O it does stays inside the lift that calls it.
    private static ThrowingFn1<Long, InputStream> copying(long count, OutputStream target) {
        return input -> {
            var left = count;

            while (left > 0) {
                var chunk = input.readNBytes((int) Math.min(left, CHUNK));
                /// At the file's end the skip of what is missing fails (`EOFException`).
                if (chunk.length == 0) {
                    input.skipNBytes(left);
                }

                target.write(chunk);
                left -= chunk.length;
            }

            return count;
        };
    }

    /// A file opened for reading (and for forcing to the disk): a channel that can read is opened here and nowhere else.
    static Result<FileChannel> readChannel(Path file, Fn1<Cause, Throwable> failure, LinkOption... links) {
        var options = new HashSet<OpenOption>(Arrays.asList(links));

        options.add(StandardOpenOption.READ);

        return Result.lift(failure, (ThrowingFn0<FileChannel>)() -> FileChannel.open(file, options));
    }

    /// The first `limit` bytes of a file and the file's whole length, no link followed: a file longer than the limit is never read whole.
    static Result<Head> headOf(Path file, int limit, Fn1<Cause, Throwable> failure) {
        return openedNoFollow(file, failure).flatMap(input -> closedAfter(input,
                                                                          Result.lift(failure,
                                                                                      (ThrowingFn0<Head>)() -> Head.head(input.readNBytes(limit),
                                                                                                                         Files.readAttributes(file,
                                                                                                                                              BasicFileAttributes.class,
                                                                                                                                              LinkOption.NOFOLLOW_LINKS).size())),
                                                                          failure));
    }

    /// A file opened without following a link at the leaf: the host reads above, and the test reports `ReportCounter` counts (build output under a
    /// ticket's workspace, not host text), so no read outside this adapter needs an exemption from the host-read gate.
    static Result<InputStream> openedNoFollow(Path file, Fn1<Cause, Throwable> failure) {
        return opened(file, failure, LinkOption.NOFOLLOW_LINKS);
    }

    /// THE whole-file read of the agent (R-DRIFT-1): one open, streamed to its end. A read sized by the file's reported size (the JDK's
    /// whole-file helpers) is never made: a /proc/sys file reports size 0 and its sysctl handler (proc_dointvec) answers end-of-file at any
    /// offset after 0, so such a read returned the first byte only on JDK 25 (`6` of `67584`, bigboy 2026-12-11) and the drift read failed
    /// at every poll. A stream asks for a full buffer at offset 0. `SysctlFileReadsWholeTest` reads a real /proc/sys file; the access gate
    /// (`HostReadGateTest`) keeps this the one file read of the agent.
    private static Result<byte[]> streamed(Path file,
                                           Fn1<? extends Cause, ? super Throwable> failure,
                                           LinkOption... options) {
        return opened(file, failure, options).flatMap(input -> closedAfter(input,
                                                                           Result.lift(failure, input::readAllBytes),
                                                                           failure));
    }

    /// The one open of a file for reading.
    private static Result<InputStream> opened(Path file,
                                              Fn1<? extends Cause, ? super Throwable> failure,
                                              LinkOption... options) {
        return Result.lift(failure, (ThrowingFn0<InputStream>)() -> Files.newInputStream(file, options));
    }

    /// The stream is closed on every way out of its read; a read that failed is the failure returned, a close that failed after a good read is.
    private static <T> Result<T> closedAfter(InputStream input,
                                             Result<T> read,
                                             Fn1<? extends Cause, ? super Throwable> failure) {
        return Result.lift(failure, input::close).fold(closeFailure -> read.flatMap(_ -> closeFailure.<T> result()),
                                                       _ -> read);
    }

    private static Result<Option<String>> absentIsAnAnswer(Cause cause) {
        return cause instanceof Absent
               ? success(none())
               : cause.result();
    }

    private static Fn1<HostError, Throwable> readFailure(String path) {
        return thrown -> failure(thrown, path);
    }

    static HostError failure(Throwable thrown, String path) {
        return thrown instanceof NoSuchFileException
               ? Absent.absent(path)
               : Unreadable.unreadable(path,
                                       Causes.fromThrowable(thrown).message());
    }

    private static Result<Long> usableSpace(ThrowingFn1<FileStore, Path> stores, String path) {
        return Result.lift(unreadable(path),
                           () -> stores.apply(Path.of(path))
                                       .getUsableSpace());
    }

    private static Fn1<Unreadable, Throwable> unreadable(String path) {
        return thrown -> Unreadable.unreadable(path,
                                               Causes.fromThrowable(thrown).message());
    }

    private static Fn1<NotRun, Throwable> notRun(List<String> argv) {
        return thrown -> NotRun.notRun(String.join(" ", argv),
                                       Causes.fromThrowable(thrown).message());
    }

    /// The files seam over a root: `find` reads text, `present` asks about a file without decoding it.
    record Rooted(Path root) implements HostFiles {
        public Rooted(Path root) {
            this.root = root;
            Components.nonNull(this);
        }

        public static Rooted rooted(Path root) {
            return new Rooted(root);
        }

        @Override
        public Result<Option<String>> find(String path) {
            return HostAdapters.find(root, path);
        }

        @Override
        public Result<Boolean> present(String path) {
            return HostAdapters.present(root, path);
        }
    }

    /// The statfs seam over a lookup of the filesystem holding a path: `device` is the path's `st_dev`, `freeBytes` the usable bytes.
    record FileStores(ThrowingFn1<FileStore, Path> stores) implements DiskProbe {
        public FileStores(ThrowingFn1<FileStore, Path> stores) {
            this.stores = stores;
            Components.nonNull(this);
        }

        public static FileStores fileStores(ThrowingFn1<FileStore, Path> stores) {
            return new FileStores(stores);
        }

        @Override
        public Result<Long> device(String path) {
            return Result.lift(unreadable(path),
                               (ThrowingFn0<Long>)() -> (Long) Files.getAttribute(Path.of(path), "unix:dev"));
        }

        @Override
        public Result<Long> freeBytes(String path) {
            return HostAdapters.usableSpace(stores, path);
        }
    }

    record unused() implements HostAdapters {}
}
