package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostError.NotRun;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;
import org.pragmatica.temper.v2.agent.seam.HostFiles;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The one adapter boundary of the agent: the JDK file, statfs and process calls behind the seams. Everything above it
/// takes a seam and returns a `Result`.
public sealed interface HostAdapters {
    /// Reads files under `root`, the host path `/proc/meminfo` being `<root>/proc/meminfo`. Production passes `/`. A path
    /// that leaves the root after normalisation (`/../x`) is refused.
    static HostFiles rootedFiles(Path root) {
        return path -> find(root, path);
    }

    /// The usable bytes of the filesystem holding the path (`FileStore.getUsableSpace`, statfs's `f_bavail`).
    static DiskProbe fileStoreDisk() {
        return HostAdapters::usableSpace;
    }

    /// Starts the argument vector, merges standard error into standard output and waits for the exit. It sets no deadline:
    /// the caller that needs one (every `systemctl` and `docker` call does) wraps it.
    static CommandRunner processRunner() {
        return HostAdapters::run;
    }

    private static Result<Option<String>> find(Path root, String path) {
        return confined(root, path).flatMap(file -> readIfPresent(file, path));
    }

    private static Result<Path> confined(Path root, String path) {
        var base = root.normalize();
        var target = base.resolve("." + path).normalize();

        return target.startsWith(base)
               ? success(target)
               : HostError.Malformed.malformed("host path", path + " leaves the root").result();
    }

    private static Result<Option<String>> readIfPresent(Path file, String path) {
        return Files.exists(file)
               ? Result.lift(unreadable(path), () -> some(Files.readString(file)))
               : success(none());
    }

    private static Result<Long> usableSpace(String path) {
        return Result.lift(unreadable(path),
                           () -> Files.getFileStore(Path.of(path)).getUsableSpace());
    }

    private static Result<CommandOutput> run(List<String> argv) {
        return Result.lift(notRun(argv),
                           () -> new ProcessBuilder(argv).redirectErrorStream(true)
                                                         .start())
                     .flatMap(process -> collect(process, argv));
    }

    private static Result<CommandOutput> collect(Process process, List<String> argv) {
        return Result.all(Result.lift(notRun(argv),
                                      (ThrowingFn0<String>)() -> new String(process.getInputStream().readAllBytes(),
                                                                            StandardCharsets.UTF_8)),
                          Result.lift(notRun(argv),
                                      (ThrowingFn0<Integer>) process::waitFor))
                     .map((output, exit) -> CommandOutput.commandOutput(exit, output));
    }

    private static Fn1<Unreadable, Throwable> unreadable(String path) {
        return thrown -> Unreadable.unreadable(path,
                                               Causes.fromThrowable(thrown).message());
    }

    private static Fn1<NotRun, Throwable> notRun(List<String> argv) {
        return thrown -> NotRun.notRun(String.join(" ", argv),
                                       Causes.fromThrowable(thrown).message());
    }

    record unused() implements HostAdapters {}
}
