package org.pragmatica.temper.v2.cli.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.cli.MutantsFile;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.Sources;
import org.pragmatica.temper.v2.protocol.spec.WorkspaceConfinement;


/// The bundle of a working directory's `<base>..HEAD`, made by the `git` on the path (`git bundle create - <base>..HEAD`, its ref
/// named `HEAD`). A tree with any changed or untracked path (`git status --porcelain` prints a line) is refused before the bundle is
/// made, naming the count of paths: the build would run `HEAD` while the user's disk differs, and an edit would be left out without a
/// word. The inherited `GIT_*` variables are dropped, so a hook's repository never stands in for `--src`. A git that cannot
/// be started, or that refuses (an unknown base, no repository, an empty range), is a usage refusal carrying git's own text.
/// The partner is the agent's `SourceWorkspace`, which carries what this side does not, on purpose: its git runs under a pinned
/// environment and a deadline because the bundle it reads is untrusted, while this git is the user's own, on their own repository, run
/// from their terminal (their config applies and Ctrl-C bounds it). Both sides refuse a tree that is not the committed one: this one
/// before the bundle, the agent after the checkout.
/// Standard error is read after standard output: git writes only a line to it, so it never fills while output is pending.
public sealed interface GitSources {
    Sources GIT = new Working();

    /// The working directory as a source: the bundle of its `<base>..HEAD`, and the one definitions file of a mutate (C-MUTATE-WIRE), which must be `.temper/mutants.json` of the directory.
    record Working() implements Sources {
        @Override
        public Result<Sources.Bundle> bundle(String directory, String base) {
            return clean(directory).flatMap(_ -> head(directory))
                        .flatMap(head -> bundled(directory, base, head));
        }

        @Override
        public Result<String> definitions(String directory, String spec) {
            return fixed(directory, spec).flatMap(file -> confined(directory, file))
                                         .flatMap(GitSources::readText);
        }
    }

    private static Result<Path> fixed(String directory, String spec) {
        var expected = Path.of(directory).resolve(MutantsFile.FIXED).toAbsolutePath().normalize();

        return Path.of(spec)
                   .toAbsolutePath()
                   .normalize()
                   .equals(expected)
               ? Result.success(expected)
               : Refusal.usage("mutate: --spec must be the file " + MutantsFile.FIXED
                              + " of --src (" + expected
                              + "): the definitions travel in the source at the submitted sha, not " + spec).result();
    }

    /// The file as the agent confines it (`WorkspaceFiles`, one text `WorkspaceConfinement.OUTSIDE`): the file is not itself a link, and its real parent lies inside the real directory. A file that is not there passes, the read says so.
    /// The agent reads the checkout of the submitted sha, which carries a link as a link; this reads the working file, which is that sha's file (the clean-tree check) and so is judged the same way (#406, v421a F2).
    private static Result<Path> confined(String directory, Path file) {
        return linked(directory, file)
               ? Refusal.usage(WorkspaceConfinement.OUTSIDE.apply(MutantsFile.FIXED).message()).<Path> result()
               : Result.success(file);
    }

    /// Fail closed (design-out, not recovery): a path whose real location cannot be read is treated as outside, so the agent never sees a file submit could not vouch for.
    private static boolean linked(String directory, Path file) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Boolean>)() -> Files.isSymbolicLink(file)
                                                       || Files.exists(file.getParent())
                                                          && !file.getParent()
                                                                  .toRealPath()
                                                                  .startsWith(Path.of(directory).toRealPath()))
                     .fold(_ -> true, linked -> linked);
    }

    private static Result<String> readText(Path file) {
        return Result.lift(failure -> Refusal.usage("mutate: cannot read " + MutantsFile.FIXED
                                                   + " (" + file
                                                   + "): " + failure.getMessage()),
                           () -> Files.readString(file));
    }

    /// What a finished git left: its exit status, its standard output as bytes and its standard error as text.
    record Ran(int exit, byte[] output, String errors) {
        public static Ran ran(int exit, byte[] output, String errors) {
            return new Ran(exit, output, errors);
        }
    }

    private static Result<Unit> clean(String directory) {
        return git(directory, "status", "--porcelain").flatMap(GitSources::untouched);
    }

    private static Result<Unit> untouched(byte[] status) {
        return changed(new String(status, StandardCharsets.UTF_8).lines().count());
    }

    private static Result<Unit> changed(long paths) {
        return paths == 0
               ? Result.success(Unit.unit())
               : Refusal.usage(paths + (paths == 1
                                        ? " changed path"
                                        : " changed paths")
                              + " in the working tree: commit or stash them, a bundle holds HEAD only").<Unit> result();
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
