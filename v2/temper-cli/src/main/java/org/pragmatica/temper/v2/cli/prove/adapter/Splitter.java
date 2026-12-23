package org.pragmatica.temper.v2.cli.prove.adapter;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Contract;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;


/// Runs a module's splitter (`python3 -B -E <splitter> --shards N --index I`) for every shard, in a temporary directory that holds
/// the splitter's directory as the branch point has it and the module's `src/test/java` as the head has it, and nothing of the
/// working tree. Each run has `limit`. The directory is removed however the runs end.
record Splitter(String directory, String point, String head, Duration limit) {
    static Splitter splitter(String directory, String point, String head, Duration limit) {
        return new Splitter(directory, point, head, limit);
    }

    Result<List<List<String>>> lists(String module, String script, int shards) {
        var tests = (module.isEmpty()
                     ? ""
                     : module + "/") + "src/test/java/";
        var beside = script.substring(0, script.lastIndexOf('/') + 1);

        return Result.all(GitScope.blobs(directory,
                                         point,
                                         path -> path.startsWith(beside) && !path.startsWith(tests)),
                          GitScope.blobs(directory,
                                         head,
                                         path -> path.startsWith(tests)))
                     .flatMap((tools, sources) -> unpacked(module, script, shards, tools, sources));
    }

    private Result<List<List<String>>> unpacked(String module,
                                                String script,
                                                int shards,
                                                Map<String, byte[]> tools,
                                                Map<String, byte[]> sources) {
        if (!tools.containsKey(script)) {
            return Refusal.usage(module + ": the splitter " + script + " is not in the branch point").<List<List<String>>> result();
        }

        var files = new TreeMap<>(tools);

        files.putAll(sources);

        return Result.lift(Splitter::unprepared,
                           () -> Files.createTempDirectory("temper-split"))
                     .flatMap(root -> inside(root, module, script, shards, files));
    }

    private Result<List<List<String>>> inside(Path root,
                                              String module,
                                              String script,
                                              int shards,
                                              Map<String, byte[]> files) {
        var lists = written(root.resolve("tree"), files).flatMap(_ -> all(root, module, script, shards));

        remove(root);

        return lists;
    }

    private Result<List<Path>> written(Path tree, Map<String, byte[]> files) {
        return Result.allOf(files.entrySet()
                                 .stream()
                                 .map(file -> written(tree.resolve(file.getKey()),
                                                      file.getValue()))
                                 .toList()).mapError(Refusal::together);
    }

    private static Result<Path> written(Path target, byte[] content) {
        return Result.lift(Splitter::unprepared,
                           () -> Files.write(Files.createDirectories(target.getParent()).resolve(target.getFileName()),
                                             content));
    }

    /// Stops at the first shard that fails.
    private Result<List<List<String>>> all(Path root, String module, String script, int shards) {
        var lists = new ArrayList<List<String>>();

        for (var index = 1; index <= shards; index++) {
            var one = one(root, module, script, shards, index).onSuccess(lists::add);

            if (one.isFailure()) {
                return one.map(_ -> List.of());
            }
        }

        return Result.success(List.copyOf(lists));
    }

    private Result<List<String>> one(Path root, String module, String script, int shards, int index) {
        return shard(root, script, shards, index).mapError(cause -> Refusal.usage(module
                                                                                 + ": splitter " + script
                                                                                 + " shard " + index
                                                                                 + "/" + shards
                                                                                 + ": " + cause.message()));
    }

    private Result<List<String>> shard(Path root, String script, int shards, int index) {
        var out = root.resolve("out");
        var errors = root.resolve("errors");

        return Result.lift(Splitter::unrun,
                           () -> new ProcessBuilder("python3",
                                                    "-B",
                                                    "-E",
                                                    script,
                                                    "--shards",
                                                    Integer.toString(shards),
                                                    "--index",
                                                    Integer.toString(index)).directory(root.resolve("tree").toFile())
                                                                            .redirectOutput(out.toFile())
                                                                            .redirectError(errors.toFile())
                                                                            .start())
                     .flatMap(this::ended)
                     .flatMap(exit -> exit == 0
                                      ? classes(out)
                                      : failed(exit, errors));
    }

    private Result<Integer> ended(Process process) {
        return Result.lift(Splitter::unrun,
                           (ThrowingFn0<Boolean>)() -> process.waitFor(limit.toMillis(),
                                                                       TimeUnit.MILLISECONDS))
                     .flatMap(done -> done
                                      ? Result.success(process.exitValue())
                                      : stopped(process));
    }

    private Result<Integer> stopped(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();

        return Refusal.usage("did not end in " + limit.toSeconds() + " s").result();
    }

    private static Result<List<String>> classes(Path out) {
        return text(out).map(printed -> Arrays.stream(printed.split(","))
                                              .map(String::strip)
                                              .filter(name -> !name.isEmpty())
                                              .toList())
                   .flatMap(Splitter::named);
    }

    private static Result<List<String>> named(List<String> names) {
        if (names.isEmpty()) {
            return Refusal.usage("printed no class").result();
        }

        return names.stream()
                    .anyMatch(name -> name.lines()
                                          .count() > 1)
               ? Refusal.usage("printed class names on separate lines, not separated by commas").result()
               : Result.success(names);
    }

    private static Result<List<String>> failed(int exit, Path errors) {
        return text(errors).flatMap(printed -> Refusal.usage("exit " + exit
                                                            + ": " + printed.lines()
                                                                            .filter(line -> !line.isBlank())
                                                                            .reduce((_, later) -> later)
                                                                            .orElse("no error text")).<List<String>> result());
    }

    private static Result<String> text(Path file) {
        return Result.lift(Splitter::unrun, () -> new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    }

    /// Best effort: a file that cannot be removed stays in the temporary directory of the machine.
    @Contract
    private static void remove(Path root) {
        Result.lift(Splitter::unprepared,
                    () -> {
                        try (var paths = Files.walk(root)) {
                        return paths.sorted(Comparator.reverseOrder())
                                    .map(Path::toFile)
                                    .map(File::delete)
                                    .toList();
                    }
                    });
    }

    private static Cause unprepared(Throwable failure) {
        return Refusal.usage("cannot prepare the splitter's directory: " + failure.getMessage());
    }

    private static Cause unrun(Throwable failure) {
        return Refusal.usage("cannot run python3: " + failure.getMessage());
    }
}
