package org.pragmatica.temper.v2.controller;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.Arguments.Applied;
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

    /// By `-pl` or `-f`, or through the profile that adds the module: with no `-pl` at all, or with `-amd`. `-am` adds only what a module needs, and nothing needs this one.
    private boolean selected(Arguments arguments) {
        var projects = values(arguments, MavenOption.PROJECTS).toList();
        var files = values(arguments, MavenOption.FILE).toList();

        return projects.stream()
                       .anyMatch(this::names) || files.stream()
                                                      .anyMatch(this::names) || (values(arguments,
                                                                                        MavenOption.ACTIVATE_PROFILES).anyMatch(profile::equals)
                                                                                 && files.stream()
                                                                                         .allMatch(this::above)
                                                                                 && (projects.isEmpty() || arguments.options()
                                                                                                                    .stream()
                                                                                                                    .anyMatch(option -> option.option() == MavenOption.ALSO_MAKE_DEPENDENTS)));
    }

    private boolean names(String value) {
        return directory(value).equals(module) || value.endsWith(":" + module.substring(module.lastIndexOf('/') + 1));
    }

    /// Whether the build of this pom reaches the module: the root, or a directory above it.
    private boolean above(String file) {
        var directory = directory(file);

        return directory.isEmpty() || module.startsWith(directory + "/");
    }

    private static String directory(String path) {
        return path.replaceFirst("^\\./", "")
                   .replaceFirst("(^|/)pom\\.xml$",
                                 "")
                   .replaceFirst("/$", "");
    }

    private static Stream<String> values(Arguments arguments, MavenOption wanted) {
        return arguments.options()
                        .stream()
                        .filter(option -> option.option() == wanted)
                        .map(Applied::value)
                        .flatMap(value -> value.stream())
                        .flatMap(value -> Arrays.stream(value.split(",")))
                        .map(String::trim);
    }
}
