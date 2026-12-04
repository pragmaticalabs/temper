package org.pragmatica.temper.v2.cli.adapter;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.github.GitHubError;


/// The one place `gh` is run: found on the PATH of `environment` laid over this process's own (the JVM resolves a command through its
/// parent's PATH, never the child's), killed at `timeout`, stdout returned only for exit 0. `call` is a label for the failure text: the
/// argv can carry a whole GraphQL document.
public record GhProcess(Duration timeout, Map<String, String> environment) {
    public static GhProcess ghProcess(Duration timeout, Map<String, String> environment) {
        return new GhProcess(timeout, environment);
    }

    public Result<String> run(String call, List<String> args) {
        return Result.lift(e -> notRunnable(call, e),
                           () -> Files.createTempFile("gh-out", ".txt"))
                     .flatMap(out -> Result.lift(e -> notRunnable(call, e),
                                                 () -> Files.createTempFile("gh-err", ".txt"))
                                           .flatMap(err -> executable(call).flatMap(exe -> run(call, exe, args, out, err))
                                                                     .onResultRun(() -> discard(out, err))));
    }

    private static void discard(Path... files) {
        Stream.of(files).forEach(file -> file.toFile()
                                             .delete());
    }

    private Result<Path> executable(String call) {
        var path = environment.getOrDefault("PATH",
                                            Option.option(System.getenv("PATH")).or(""));

        return Option.from(Stream.of(path.split(File.pathSeparator))
                                 .filter(dir -> !dir.isEmpty())
                                 .map(dir -> Path.of(dir, "gh"))
                                 .filter(Files::isRegularFile)
                                 .filter(Files::isExecutable)
                                 .findFirst()).toResult(GitHubError.NotRunnable.notRunnable(call,
                                                                                            "gh is not an executable on the PATH"));
    }

    private Result<String> run(String call, Path executable, List<String> args, Path out, Path err) {
        var command = new ArrayList<String>();

        command.add(executable.toString());
        command.addAll(args);
        var builder = new ProcessBuilder(command).redirectOutput(out.toFile()).redirectError(err.toFile());

        builder.environment().putAll(environment);

        return Result.lift(e -> notRunnable(call, e),
                           () -> builder.start())
                     .flatMap(process -> finish(call, process, out, err));
    }

    private Result<String> finish(String call, Process process, Path out, Path err) {
        return Result.lift(e -> notRunnable(call, e),
                           () -> process.waitFor(timeout.toMillis(),
                                                 TimeUnit.MILLISECONDS))
                     .flatMap(done -> done
                                      ? exited(call,
                                               process.exitValue(),
                                               out,
                                               err)
                                      : killed(call, process));
    }

    private Result<String> exited(String call, int exit, Path out, Path err) {
        return exit == 0
               ? Result.lift(e -> notRunnable(call, e), () -> Files.readString(out))
               : Result.lift(e -> notRunnable(call, e),
                             () -> Files.readString(err))
                       .flatMap(detail -> GitHubError.CallFailed.callFailed(call,
                                                                            exit,
                                                                            detail.strip())
                                                                .result());
    }

    private Result<String> killed(String call, Process process) {
        process.destroyForcibly();

        return GitHubError.TimedOut.timedOut(call,
                                             timeout.toSeconds())
                                   .result();
    }

    private static GitHubError.NotRunnable notRunnable(String call, Throwable e) {
        return GitHubError.NotRunnable.notRunnable(call,
                                                   String.valueOf(e.getMessage()));
    }
}
