package org.pragmatica.temper.v2.agent.adapter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;


/// The one adapter boundary of the agent: the JDK file, statfs and process calls behind the seams. Everything above it
/// takes a seam and returns a `Result`.
public sealed interface HostAdapters {
    /// Reads files under `root`, the host path `/proc/meminfo` being `<root>/proc/meminfo`. Production passes `/`. A path
    /// that leaves the root after normalisation (`/../x`) is refused.
    static HostFiles rootedFiles(Path root) {
        return path -> confined(root, path).flatMap(file -> readIfPresent(file, path));
    }

    /// The usable bytes of the filesystem holding the path (`FileStore.getUsableSpace`, statfs's `f_bavail`).
    static DiskProbe fileStoreDisk() {
        return path -> Result.lift(thrown -> HostError.Unreadable.unreadable(path,
                                                                             Causes.fromThrowable(thrown).message()),
                                   () -> Files.getFileStore(Path.of(path)).getUsableSpace());
    }

    /// Starts the argument vector, merges standard error into standard output and waits for the exit. It sets no deadline:
    /// the caller that needs one (every `systemctl` and `docker` call does) wraps it.
    static CommandRunner processRunner() {
        return argv -> Result.lift(thrown -> HostError.NotRun.notRun(String.join(" ", argv),
                                                                     Causes.fromThrowable(thrown).message()),
                                   () -> start(argv));
    }

    private static Result<Path> confined(Path root, String path) {
        var base = root.normalize();
        var target = base.resolve("." + path).normalize();

        return target.startsWith(base)
               ? Result.success(target)
               : HostError.Malformed.malformed("host path", path + " leaves the root").result();
    }

    private static Result<Option<String>> readIfPresent(Path file, String path) {
        return Files.exists(file)
               ? Result.lift(thrown -> HostError.Unreadable.unreadable(path,
                                                                       Causes.fromThrowable(thrown).message()),
                             () -> Option.some(Files.readString(file)))
               : Result.success(Option.none());
    }

    private static CommandOutput start(List<String> argv) throws IOException, InterruptedException {
        var process = new ProcessBuilder(argv).redirectErrorStream(true).start();
        var output = new String(process.getInputStream().readAllBytes(),
                                StandardCharsets.UTF_8);

        return CommandOutput.commandOutput(process.waitFor(), output);
    }

    record unused() implements HostAdapters {}
}
