package org.pragmatica.temper.v2.cli.prove.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.prove.ScopeInput;


/// Reads the scope input from git objects, never the working tree: the branch point of base and head, the paths changed between it and
/// head (`-z`, a rename as its two paths), and every XML file of both commits. A missing ref, or other than one branch point, is
/// refused naming the refs. Replacement objects and the inherited `GIT_*` variables are ignored.
public sealed interface GitScope {
    static Result<ScopeInput> read(String directory, String base, String head) {
        return Result.all(commit(directory, base), commit(directory, head)).flatMap((from, to) -> branchPoint(directory,
                                                                                                              base,
                                                                                                              head,
                                                                                                              from,
                                                                                                              to).flatMap(point -> input(directory,
                                                                                                                                         point,
                                                                                                                                         to)));
    }

    /// The commit a ref names.
    static Result<String> commit(String directory, String ref) {
        return git(directory, "rev-parse", "--verify", "--quiet", "--end-of-options", ref + "^{commit}").map(output -> new String(output,
                                                                                                                                  StandardCharsets.UTF_8).strip())
                  .mapError(_ -> Refusal.usage("no commit at ref " + ref + " in " + directory));
    }

    /// The one branch point of the two commits; `base` and `head` are the refs a refusal names.
    static Result<String> branchPoint(String directory, String base, String head, String from, String to) {
        var none = Refusal.usage("no single branch point of " + base + " and " + head);
        // `merge-base` exits 1 when the histories are unrelated.
        return git(directory, "merge-base", "--all", from, to).mapError(_ -> none)
                  .map(output -> new String(output, StandardCharsets.UTF_8).lines()
                                                                           .toList())
                  .flatMap(points -> Option.from(points.stream().findFirst())
                                           .filter(_ -> points.size() == 1)
                                           .toResult(none));
    }

    /// The scope input of the changes between two commits.
    static Result<ScopeInput> input(String directory, String point, String head) {
        return Result.all(texts(directory, point, GitScope::planned),
                          texts(directory, head, GitScope::planned),
                          changed(directory, point, head)).map(ScopeInput::scopeInput);
    }

    private static Result<List<String>> changed(String directory, String point, String head) {
        return git(directory,
                   "diff-tree",
                   "-r",
                   "-z",
                   "--name-only",
                   "--no-renames",
                   "--ignore-submodules=none",
                   point,
                   head).map(GitScope::records);
    }

    private static boolean xml(String path) {
        return path.endsWith(".xml");
    }

    /// What the plan reads of a commit: the poms, and what Maven adds to every command line.
    private static boolean planned(String path) {
        return xml(path) || path.equals(".mvn/maven.config");
    }

    private static List<String> records(byte[] output) {
        return Arrays.stream(new String(output, StandardCharsets.UTF_8).split("\0"))
                     .filter(record -> !record.isEmpty())
                     .toList();
    }

    record Blob(String id, String path) {
        static Blob blob(String record) {
            var tab = record.indexOf('\t');
            var head = record.substring(0, tab).split(" ");

            return new Blob(head[2], record.substring(tab + 1));
        }
    }

    /// The files of a commit that `wanted` takes, by path in the repository, as text.
    static Result<Map<String, String>> texts(String directory, String commit, Predicate<String> wanted) {
        return blobs(directory, commit, wanted).map(GitScope::decoded);
    }

    /// The same files as their bytes.
    static Result<Map<String, byte[]>> blobs(String directory, String commit, Predicate<String> wanted) {
        return git(directory, "ls-tree", "-r", "-z", "--full-tree", commit).map(output -> records(output).stream()
                                                                                                 .filter(record -> record.contains(" blob "))
                                                                                                 .map(Blob::blob)
                                                                                                 .filter(blob -> wanted.test(blob.path()))
                                                                                                 .toList())
                  .flatMap(blobs -> contents(directory, blobs));
    }

    private static Map<String, String> decoded(Map<String, byte[]> files) {
        var texts = new TreeMap<String, String>();

        files.forEach((path, bytes) -> texts.put(path, new String(bytes, StandardCharsets.UTF_8)));

        return texts;
    }

    /// The URL of the `origin` remote, none when there is no such remote.
    static Option<String> originUrl(String directory) {
        return git(directory, "config", "--get", "remote.origin.url").map(output -> new String(output,
                                                                                               StandardCharsets.UTF_8).strip())
                  .option();
    }

    /// One `cat-file --batch` over the blob ids, fed from a file so that neither pipe can fill while the other is read.
    private static Result<Map<String, byte[]>> contents(String directory, List<Blob> blobs) {
        return request(blobs).flatMap(request -> run(directory, request, "cat-file", "--batch"))
                      .flatMap(output -> Result.lift(failure -> Refusal.usage("cannot read the git answer: " + failure.getMessage()),
                                                     (ThrowingFn0<Map<String, byte[]>>)() -> split(output, blobs)));
    }

    private static Result<Path> request(List<Blob> blobs) {
        return Result.lift(GitScope::unwritten,
                           () -> Files.createTempFile("temper-prove", ".ids"))
                     .onSuccess(file -> file.toFile()
                                            .deleteOnExit())
                     .flatMap(file -> Result.lift(GitScope::unwritten,
                                                  () -> Files.write(file,
                                                                    blobs.stream().map(Blob::id).toList())));
    }

    private static Cause unwritten(Throwable failure) {
        return Refusal.usage("cannot write the git request: " + failure.getMessage());
    }

    /// `<id> blob <size>\n<content>\n` per request, in order.
    private static Map<String, byte[]> split(byte[] output, List<Blob> blobs) {
        var files = new TreeMap<String, byte[]>();
        var position = 0;

        for (var blob : blobs) {
            var end = position;

            while (output[end] != '\n') {
                end++;
            }

            var header = new String(output, position, end - position, StandardCharsets.UTF_8);
            var size = Integer.parseInt(header.substring(header.lastIndexOf(' ') + 1));

            files.put(blob.path(), Arrays.copyOfRange(output, end + 1, end + 1 + size));
            position = end + size + 2;
        }

        return files;
    }

    private static Result<byte[]> git(String directory, String... arguments) {
        return run(directory, Path.of("/dev/null"), arguments);
    }

    private static Result<byte[]> run(String directory, Path input, String... arguments) {
        return Result.lift(GitScope::unrun,
                           () -> builder(directory, input, arguments).start())
                     .flatMap(GitScope::finished)
                     .flatMap(ran -> ran.exit() == 0
                                     ? Result.success(ran.output())
                                     : Refusal.usage("git " + String.join(" ", arguments) + ": " + ran.errors().strip()).<byte[]> result());
    }

    record Ran(int exit, byte[] output, String errors) {
        static Ran ran(int exit, byte[] output, String errors) {
            return new Ran(exit, output, errors);
        }
    }

    private static ProcessBuilder builder(String directory, Path input, String... arguments) {
        var command = new ArrayList<String>(List.of("git", "--no-replace-objects", "-C", directory));

        command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command).redirectInput(input.toFile());

        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));

        return builder;
    }

    /// Standard error is read after standard output: git writes only a line or two to it.
    private static Result<Ran> finished(Process process) {
        return Result.all(Result.lift(GitScope::unrun,
                                      () -> process.getInputStream()
                                                   .readAllBytes()),
                          Result.lift(GitScope::unrun,
                                      () -> process.getErrorStream()
                                                   .readAllBytes()))
                     .flatMap((output, errors) -> Result.lift(GitScope::unrun,
                                                              () -> process.waitFor())
                                                        .map(exit -> Ran.ran(exit,
                                                                             output,
                                                                             new String(errors, StandardCharsets.UTF_8))));
    }

    private static Cause unrun(Throwable failure) {
        return Refusal.usage("git could not run: " + failure.getMessage());
    }

    record unused() implements GitScope {}
}
