package org.pragmatica.temper.v2.controller;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.Arguments.MavenOption;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// Modules whose integration tests bind fixed ports (temper#604): two jobs that run the same one fail each other on one host. The controller reads this from the command,
/// nobody types it. The row goes when pragmatica#4570 is merged (these tests then claim their ports machine-wide)
/// and no job of an older commit is left; an empty table is no rule. A ticket pinned to the host waits, it does not move.
/// KNOWN LIMIT: an `exec` or `script` ticket that starts such tests itself is not seen, and `-DskipITs` is not read (the job then only waits without need).
record FixedPorts(String repo, String module, String profile) {
    private static final List<FixedPorts> TABLE = List.of(new FixedPorts("pragmaticalabs/pragmatica",
                                                                         "aether/forge/forge-tests",
                                                                         "with-e2e"));

    /// Whether both run the integration tests of one module of the table.
    static boolean clash(Spec left, Spec right) {
        return TABLE.stream().anyMatch(row -> row.runs(left) && row.runs(right));
    }

    private boolean runs(Spec spec) {
        var arguments = Arguments.arguments(spec.args());

        return repo.equalsIgnoreCase(spec.repo())
               && arguments.runsIntegrationTests()
               && selected(arguments);
    }

    /// The build reaches the module: its pom is the module's own, `-pl` names it, or the profile adds it and `-pl` picks nothing else (empty, exclusions only, or `-amd`); an
    /// exclusion that names it takes it out. `-am` adds only what a module needs, and nothing needs this one. A path that cannot be read here (a `${...}`, absolute, with `..`)
    /// counts as reaching it: the job then waits without need, instead of failing another.
    private boolean selected(Arguments arguments) {
        var files = values(arguments, MavenOption.FILE).toList();

        return files.isEmpty()
               ? reachedFrom("", arguments)
               : files.stream()
                      .anyMatch(file -> directory("", file).filter(base -> !reachedFrom(base, arguments))
                                                 .isEmpty());
    }

    private boolean reachedFrom(String base, Arguments arguments) {
        var projects = values(arguments, MavenOption.PROJECTS).toList();
        var picked = projects.stream().filter(value -> !excludes(value)).toList();
        var takenOut = projects.stream()
                               .filter(FixedPorts::excludes)
                               .anyMatch(value -> names(base,
                                                        value.substring(1)).or(false));
        var named = picked.stream().anyMatch(value -> names(base, value).or(true));

        return ! takenOut && (named || base.equals(module) || addedByProfile(base, picked, arguments));
    }

    private boolean addedByProfile(String base, List<String> picked, Arguments arguments) {
        return values(arguments, MavenOption.ACTIVATE_PROFILES).map(FixedPorts::selector)
                     .anyMatch(value -> profile.equals(value) || unreadable(value))
               && (base.isEmpty() || module.startsWith(base + "/"))
               && (picked.isEmpty() || arguments.options()
                                                .stream()
                                                .anyMatch(option -> option.option() == MavenOption.ALSO_MAKE_DEPENDENTS));
    }

    /// Whether one value of `-pl` is the module, by path from the pom's directory or by artifact id; none when it cannot be read.
    private Option<Boolean> names(String base, String value) {
        var selector = selector(value);

        return selector.contains(":") && !unreadable(selector)
               ? Option.some(selector.endsWith(":" + module.substring(module.lastIndexOf('/') + 1)))
               : directory(base, selector).map(module::equals);
    }

    private static boolean excludes(String value) {
        return value.startsWith("!") || value.startsWith("-");
    }

    /// A profile or project without Maven's `+` (pick) and `?` (optional) marks.
    private static String selector(String value) {
        return value.replaceFirst("^\\+?\\??", "");
    }

    private static boolean unreadable(String value) {
        return value.contains("$") || value.contains("..") || value.startsWith("/");
    }

    /// The directory of a pom or module path, seen from `base`, as a path from the repository's root; none when it cannot be read.
    private static Option<String> directory(String base, String path) {
        return Option.some(path)
                     .filter(value -> !unreadable(value))
                     .map(value -> Stream.of((base + "/" + value).replaceFirst("/[^/]+\\.xml$", "").split("/"))
                                         .filter(part -> !part.isEmpty() && !part.equals("."))
                                         .collect(Collectors.joining("/")));
    }

    private static Stream<String> values(Arguments arguments, MavenOption wanted) {
        return arguments.options()
                        .stream()
                        .filter(option -> option.option() == wanted)
                        .flatMap(option -> option.value()
                                                 .stream())
                        .flatMap(value -> Stream.of(value.split(",")))
                        .map(String::trim);
    }
}
