package org.pragmatica.temper.v2.cli.adapter;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.Sources;


/// The bundle of a working directory's `<base>..HEAD`, made by the `git` on the path (`git bundle create - <base>..HEAD`, its ref
/// named `HEAD`). The inherited `GIT_*` variables are dropped, so a hook's repository never stands in for `--src`. A git that cannot
/// be started, or that refuses (an unknown base, no repository, an empty range), is a usage refusal carrying git's own text.
/// Standard error is read after standard output: git writes only a line to it, so it never fills while output is pending.
public sealed interface GitSources {
    Sources GIT = (directory, base) -> head(directory).flatMap(head -> bundled(directory, base, head));

    /// What a finished git left: its exit status, its standard output as bytes and its standard error as text.
    record Ran(int exit, byte[] output, String errors) {
        public static Ran ran(int exit, byte[] output, String errors) {
            return new Ran(exit, output, errors);
        }
    }

    private static Result<String> head(String directory) {
        return git(directory, "rev-parse", "HEAD").map(output -> new String(output, StandardCharsets.UTF_8).strip());
    }

    private static Result<Sources.Bundle> bundled(String directory, String base, String head) {
        return git(directory, "bundle", "create", "--quiet", "-", base + "..HEAD").map(content -> Sources.Bundle.bundle(head,
                                                                                                                        content));
    }

    private static Result<byte[]> git(String directory, String... arguments) {
        return start(directory, arguments).flatMap(GitSources::collect)
                    .flatMap(ran -> ran.exit() == 0
                                    ? Result.success(ran.output())
                                    : Refusal.usage("git " + String.join(" ", arguments) + ": " + ran.errors().strip()).<byte[]> result());
    }

    private static Result<Process> start(String directory, String... arguments) {
        var command = new ArrayList<String>(List.of("git", "-C", directory));

        command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command);

        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));

        return Result.lift(unstarted(), (ThrowingFn0<Process>) builder::start);
    }

    private static Result<Ran> collect(Process process) {
        return Result.all(Result.lift(unstarted(),
                                      (ThrowingFn0<byte[]>) process.getInputStream()::readAllBytes),
                          Result.lift(unstarted(),
                                      (ThrowingFn0<byte[]>) process.getErrorStream()::readAllBytes),
                          Result.lift(unstarted(),
                                      (ThrowingFn0<Integer>) process::waitFor))
                     .map((output, errors, exit) -> Ran.ran(exit,
                                                            output,
                                                            new String(errors, StandardCharsets.UTF_8)));
    }

    private static Fn1<Cause, Throwable> unstarted() {
        return thrown -> Refusal.usage("git could not run: " + Causes.fromThrowable(thrown).message());
    }

    record unused() implements GitSources {}
}
