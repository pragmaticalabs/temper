package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.Arguments.MavenOption;


/// The memory a small `build` is booked at (#623): one that asks more than [SubmitVerbs#PART_MEM] GiB with no `--mem-reason` is booked
/// at it. Small means a `-pl` selection, with no `-amd`, no resume point, no `--its` and no `--bootstrap`, that either only test-compiles, or
/// runs 1 to 3 `--tests` classes to the `test` phase and does not select `ember`. A test-compile of the whole tree stays as asked. This is the
/// `build` verb's rule alone: a job `prove` sends books what its plan says.
/// MARKED GUESSES: methods of one class count once; a wildcard in a class name, a goal, a phase other than clean and test, or a `-pl`
/// selection that is only exclusions leaves the request as asked.
public sealed interface SmallBuild {
    String EMBER = "ember";
    int MAX_CLASSES = 3;
    List<String> COMPILE_PHASES = List.of("clean", "test-compile");

    /// Why `argv` is small, or none when it is not.
    static Option<String> shape(List<String> argv, SubmitVerbs.Options options) {
        var arguments = Arguments.arguments(argv);
        var selected = selected(arguments);

        if (!plain(arguments, options) || selected.isEmpty()) {
            return Option.none();
        }

        if (onlyTestCompiles(arguments)) {
            return Option.some("a test-compile of selected modules");
        }

        return namesFewTests(arguments, options.tests()) && selected.stream()
                                                                    .noneMatch(SmallBuild::ember)
               ? Option.some("a build of at most " + MAX_CLASSES + " test classes")
               : Option.none();
    }

    private static boolean plain(Arguments arguments, SubmitVerbs.Options options) {
        return arguments.allClassified()
               && options.its()
                         .isEmpty()
               && !options.bootstrap()
                          .isPresent()
               && arguments.goals()
                           .isEmpty()
               && arguments.options()
                           .stream()
                           .noneMatch(applied -> applied.option() == MavenOption.RESUME_FROM || applied.option() == MavenOption.ALSO_MAKE_DEPENDENTS);
    }

    /// The `-pl` entries that select a module; `!x` and `-x` only take one away.
    private static List<String> selected(Arguments arguments) {
        return arguments.options()
                        .stream()
                        .filter(applied -> applied.option() == MavenOption.PROJECTS)
                        .flatMap(applied -> Stream.of(applied.value().or("").split(",")))
                        .map(String::strip)
                        .filter(entry -> !entry.isEmpty()
                                         && !entry.startsWith("!")
                                         && !entry.startsWith("-"))
                        .toList();
    }

    private static boolean onlyTestCompiles(Arguments arguments) {
        return arguments.phases()
                        .contains("test-compile") && COMPILE_PHASES.containsAll(arguments.phases());
    }

    private static boolean namesFewTests(Arguments arguments, List<String> tests) {
        return SubmitVerbs.isPart(tests, arguments)
               && tests.stream()
                       .noneMatch(name -> name.contains("*") || name.contains("?"))
               && tests.stream()
                       .map(name -> name.split("#", 2) [0])
                       .distinct()
                       .count() <= MAX_CLASSES;
    }

    /// The module of `aether/ember` in any spelling: a path or a coordinate that ends in it.
    private static boolean ember(String entry) {
        var trimmed = entry.replaceFirst("/+$", "");

        return trimmed.substring(Math.max(trimmed.lastIndexOf('/'),
                                          trimmed.lastIndexOf(':')) + 1)
                      .equals(EMBER);
    }

    record unused() implements SmallBuild {}
}
