package org.pragmatica.temper.v2.protocol.spec;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// The Maven arguments of a build spec, parsed once into what they mean, so a rule reads the model and never a spelling: the
/// definitions (`-Dname[=value]`, `-D name[=value]`, and `--define` written whole or as any prefix of it a parser with
/// abbreviation would expand, `--def` and longer), the lifecycle phases that run the tests, and the test goals of the surefire and
/// failsafe plugins in one canonical spelling. The value that follows a separate `-D` or `--define` is that definition's, never
/// a phase.
///
/// Maven 3.8.7 to 3.9.12 read `--define` exactly (commons-cli GnuParser: `--def=x` is an unrecognised option there); a parser
/// with abbreviation expands an unambiguous prefix. `--d` and `--de` also begin `--debug`, so no parser expands them to
/// `--define`; every prefix from `--def` up is refused whatever Maven in use.
public record Arguments(List<Definition> definitions, List<String> phases, List<String> goals) {
    public Arguments(List<Definition> definitions, List<String> phases, List<String> goals) {
        this.definitions = definitions;
        this.phases = phases;
        this.goals = goals;
        Components.nonNull(this);
    }

    /// One definition: the property it names and whether `--define` was abbreviated to spell it.
    public record Definition(String name, boolean abbreviated) {
        public Definition(String name, boolean abbreviated) {
            this.name = name;
            this.abbreviated = abbreviated;
            Components.nonNull(this);
        }

        public static Definition definition(String name, boolean abbreviated) {
            return new Definition(name, abbreviated);
        }
    }

    /// The default lifecycle from `test` on: each of these phases runs `surefire:test`.
    private static final Set<String> TEST_PHASES = Set.of("test",
                                                          "prepare-package",
                                                          "package",
                                                          "pre-integration-test",
                                                          "integration-test",
                                                          "post-integration-test",
                                                          "verify",
                                                          "install",
                                                          "deploy");

    private static final Set<String> TEST_GOALS = Set.of("surefire:test", "failsafe:integration-test", "failsafe:verify");

    /// The ways a plugin is spelled in a goal: by prefix, by artifactId, with a groupId and a version in front.
    private static final Map<String, String> PLUGINS = Map.of("surefire",
                                                              "surefire",
                                                              "maven-surefire-plugin",
                                                              "surefire",
                                                              "failsafe",
                                                              "failsafe",
                                                              "maven-failsafe-plugin",
                                                              "failsafe");

    private static final String DEFINE_LONG = "--define";
    private static final String DEFINE_SHORT = "-D";
    private static final int ABBREVIATION_FROM = "--def".length();

    public static Arguments arguments(List<String> args) {
        var heads = IntStream.iterate(0,
                                      index -> index < args.size(),
                                      index -> index + (separate(args, index)
                                                        ? 2
                                                        : 1))
                             .boxed()
                             .toList();
        var definitions = heads.stream().flatMap(index -> definitionAt(args, index).stream()).toList();
        var own = heads.stream().map(args::get).toList();

        return new Arguments(definitions,
                             own.stream().filter(TEST_PHASES::contains).toList(),
                             own.stream().flatMap(arg -> testGoal(arg).stream()).toList());
    }

    /// True when some definition names one of the properties, in any spelling.
    public boolean defines(Set<String> names) {
        return definitions.stream()
                          .anyMatch(definition -> names.contains(definition.name()));
    }

    /// True when `--define` is abbreviated to define a property that is not one of `exempt`.
    public boolean abbreviatesDefineOtherThan(Set<String> exempt) {
        return definitions.stream()
                          .anyMatch(definition -> definition.abbreviated() && !exempt.contains(definition.name()));
    }

    /// The arguments run the test phase at most once: at most one phase that includes `test`, no test goal beside such a phase,
    /// and no test goal twice.
    public boolean runsTestsAtMostOnce() {
        return phases.size() <= 1
               && (phases.isEmpty() || goals.isEmpty())
               && goals.stream()
                       .distinct()
                       .count() == goals.size();
    }

    private static Option<Definition> definitionAt(List<String> args, int index) {
        var arg = args.get(index);

        return isLongDefine(arg)
               ? longDefinition(args, index)
               : shortDefinition(args, index);
    }

    private static Option<Definition> shortDefinition(List<String> args, int index) {
        var arg = args.get(index);

        return arg.startsWith(DEFINE_SHORT) && arg.length() > DEFINE_SHORT.length()
               ? some(Definition.definition(propertyName(arg.substring(DEFINE_SHORT.length())),
                                            false))
               : separate(args, index)
                 ? some(Definition.definition(propertyName(args.get(index + 1)), false))
                 : none();
    }

    private static Option<Definition> longDefinition(List<String> args, int index) {
        var arg = args.get(index);
        var abbreviated = !optionOf(arg).equals(DEFINE_LONG);
        var equals = arg.indexOf('=');

        return equals >= 0
               ? some(Definition.definition(propertyName(arg.substring(equals + 1)), abbreviated))
               : separate(args, index)
                 ? some(Definition.definition(propertyName(args.get(index + 1)), abbreviated))
                 : abbreviated
                   ? some(Definition.definition("", true))
                   : none();
    }

    /// True when the argument is a `-D` or a `--define` (or a prefix of it) whose definition is the next argument.
    private static boolean separate(List<String> args, int index) {
        var arg = args.get(index);

        return index + 1 < args.size()
               && (arg.equals(DEFINE_SHORT) || isLongDefine(arg) && arg.indexOf('=') < 0);
    }

    private static boolean isLongDefine(String arg) {
        var option = optionOf(arg);

        return option.length() >= ABBREVIATION_FROM && DEFINE_LONG.startsWith(option);
    }

    private static String optionOf(String arg) {
        var equals = arg.indexOf('=');

        return equals < 0
               ? arg
               : arg.substring(0, equals);
    }

    private static String propertyName(String definition) {
        return optionOf(definition);
    }

    /// The test goal an argument names, in one spelling whichever way it is written: by prefix (`surefire:test`), by
    /// `groupId:artifactId:goal` or by `groupId:artifactId:version:goal`.
    private static Option<String> testGoal(String arg) {
        var parts = arg.split(":");

        return switch (parts.length) {
            case 2 -> pluginGoal(parts[0], parts[1]);
            case 3, 4 -> pluginGoal(parts[1], parts[parts.length - 1]);
            default -> none();
        };
    }

    private static Option<String> pluginGoal(String plugin, String goal) {
        return Option.option(PLUGINS.get(plugin))
                     .map(canonical -> canonical + ":" + goal)
                     .filter(TEST_GOALS::contains);
    }
}
