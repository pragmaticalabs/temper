package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.prove.ModulePaths.Outside;
import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.Arguments.Applied;
import org.pragmatica.temper.v2.protocol.spec.Arguments.MavenOption;


/// A `-pl`/`--projects` or `-rf`/`--resume-from` path that names no module of the reactor at the submitted commit is refused: Maven
/// would end the run after the queue wait with "Could not find the selected project in the reactor". A coordinate entry
/// (`:artifactId`, `group:artifactId`), an optional one (`?`) and an absolute path are left to Maven.
public sealed interface ReactorPathCheck {
    /// The command as given, or the refusal naming the first path outside the reactor at `sha`. `reactor` takes the root pom (`-f`,
    /// else `pom.xml`) and the paths (`Sources.outsideReactor`).
    static Result<List<String>> check(String kind,
                                      String sha,
                                      List<String> command,
                                      Fn2<Result<Option<Outside>>, String, List<String>> reactor) {
        var arguments = Arguments.arguments(command);
        var paths = paths(arguments);
        // Design-out: poms the walk cannot read leave the reactor unknown, and Maven judges the run.
        return paths.isEmpty()
               ? Result.success(command)
               : reactor.apply(root(arguments),
                               paths)
                        .fold(_ -> Result.success(command),
                              outside -> judged(kind, sha, command, outside));
    }

    private static Result<List<String>> judged(String kind, String sha, List<String> command, Option<Outside> outside) {
        return outside.fold(() -> Result.success(command),
                            entry -> Refusal.usage(kind
                                                  + ": " + entry.written()
                                                  + ": this pom is outside the reactor at " + sha
                                                  + "; build it with -f " + entry.path()
                                                  + "/pom.xml").<List<String>> result());
    }

    /// The last `-f` wins, as in Maven.
    private static String root(Arguments arguments) {
        return values(arguments, MavenOption.FILE).reduce((_, last) -> last)
                     .orElse("pom.xml");
    }

    private static List<String> paths(Arguments arguments) {
        var resumed = values(arguments, MavenOption.RESUME_FROM);
        var selected = values(arguments, MavenOption.PROJECTS).flatMap(value -> Stream.of(value.split(",")));

        return Stream.concat(selected, resumed)
                     .map(String::strip)
                     .map(entry -> entry.replaceFirst("^[!+-]", ""))
                     .filter(ReactorPathCheck::isPath)
                     .toList();
    }

    private static Stream<String> values(Arguments arguments, MavenOption option) {
        return arguments.options()
                        .stream()
                        .filter(applied -> applied.option() == option)
                        .map(Applied::value)
                        .flatMap(Option::stream);
    }

    private static boolean isPath(String entry) {
        return ! entry.isEmpty() && !entry.contains(":") && !entry.startsWith("?") && !entry.startsWith("/");
    }

    record unused() implements ReactorPathCheck {}
}
