package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.prove.RepoPaths;


/// A `script` ticket whose script writes a fixed path below `/tmp` is refused: tickets that run side by side on one host share `/tmp`,
/// and one can read another's result. Read are the started script and the scripts it names literally (a path from the root of the
/// repository or from the script's own directory) in the submitted commit; a name built from a variable is not followed. Comment
/// lines do not count. A `/tmp` path inside a remote command cannot be told from a local one, so it is refused too.
public sealed interface FixedTmpCheck {
    /// The port registries, which tickets must share.
    List<String> SHARED = List.of("/tmp/aether-ember-ports", "/tmp/aether-test-ports-shared");
    /// `/tmp/` where a path starts, not below another directory, and what follows it.
    Pattern FIXED = Pattern.compile("(?<![\\w./})~])(?<![\\w})][\"'])/tmp/(?=\\S)[\\w./${}*-]*");
    Pattern WORD = Pattern.compile("[\\w./-]+");
    Pattern SCRIPT_NAME = Pattern.compile(".*\\.(sh|bash|zsh|py|pl|rb)$");

    /// Success, or the usage refusal naming every file and line. `texts` gives the text of those of the asked paths that are files of
    /// the submitted commit (`Sources.texts`).
    static Result<Unit> check(String script, Fn1<Result<Map<String, String>>, Set<String>> texts) {
        return texts.apply(Set.of(script))
                    .flatMap(started -> texts.apply(named(script,
                                                          started.getOrDefault(script, "")))
                                             .flatMap(others -> judged(script, started, others)));
    }

    private static Result<Unit> judged(String script, Map<String, String> started, Map<String, String> others) {
        var found = Stream.concat(hits(script,
                                       started.getOrDefault(script, "")),
                                  others.entrySet()
                                        .stream()
                                        .filter(file -> !file.getKey()
                                                             .equals(script) && isScript(file.getKey(),
                                                                                         file.getValue()))
                                        .sorted(Map.Entry.comparingByKey())
                                        .flatMap(file -> hits(file.getKey(),
                                                              file.getValue())))
                          .toList();

        return found.isEmpty()
               ? Result.success(Unit.unit())
               : Refusal.usage("script: a fixed path below /tmp, which the tickets of a host share; write to $TMPDIR instead:\n" + String.join("\n",
                                                                                                                                               found)).<Unit> result();
    }

    private static Stream<String> hits(String file, String text) {
        var lines = text.lines().toList();

        return IntStream.range(0,
                               lines.size())
                        .filter(index -> isCode(lines.get(index)))
                        .boxed()
                        .flatMap(index -> fixed(lines.get(index)).map(path -> file + ":" + (index + 1) + ": " + path));
    }

    private static Stream<String> fixed(String line) {
        return FIXED.matcher(line)
                    .results()
                    .map(match -> match.group())
                    .filter(path -> !shared(path));
    }

    private static boolean shared(String path) {
        return SHARED.stream().anyMatch(registry -> path.equals(registry) || path.startsWith(registry + "/"));
    }

    private static boolean isCode(String line) {
        return ! line.strip()
                     .startsWith("#");
    }

    private static boolean isScript(String file, String text) {
        return SCRIPT_NAME.matcher(file).matches() || text.startsWith("#!");
    }

    /// Every word of the code lines, read as a path from the root and from the directory of `script`.
    private static Set<String> named(String script, String text) {
        return text.lines()
                   .filter(FixedTmpCheck::isCode)
                   .flatMap(line -> WORD.matcher(line)
                                        .results()
                                        .map(match -> match.group()))
                   .filter(word -> !word.startsWith("/"))
                   .flatMap(word -> Stream.of("",
                                              RepoPaths.directory(script))
                                          .flatMap(base -> RepoPaths.resolve(base, word).stream()))
                   .collect(Collectors.toSet());
    }

    record unused() implements FixedTmpCheck {}
}
