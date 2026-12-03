package org.pragmatica.temper.v2.protocol.spec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// The Maven arguments of a build spec, classified once against one table, so a rule reads the model and never a spelling.
/// Every token is exactly one of: an option of the table (`MavenOption`), the value of an option that takes one, a lifecycle
/// phase, or a goal; a token that is none of them is `unclassified`, and the spec is refused for it (fail closed: a
/// parser that expands an abbreviation, an option of another Maven version and a typo are all refused alike).
///
/// The table is Maven 3.9.12's `mvn --help` (the version of the build runner image): name, short and long form, arity. A value
/// is the next token (`-pl m`, `--projects m`) or attached (`-Pfast`, `-T1C` for the one-letter short forms, `--projects=m`);
/// a value that itself begins with `-` is refused, as Maven reads it as an option. `-D` and `--define` are options like the
/// others: their values are the definitions, and only definitions are read by the selector and local-repository rules. Only
/// phases and goals are read by the test-once rule.
public record Arguments(List<Applied> options,
                        List<Definition> definitions,
                        List<String> phases,
                        List<String> goals,
                        List<String> unclassified) {
    public Arguments(List<Applied> options,
                     List<Definition> definitions,
                     List<String> phases,
                     List<String> goals,
                     List<String> unclassified) {
        this.options = options;
        this.definitions = definitions;
        this.phases = phases;
        this.goals = goals;
        this.unclassified = unclassified;
        Components.nonNull(this);
    }

    /// One option as the split read it: the row of the table and its value (`none` for an option that takes none).
    public record Applied(MavenOption option, Option<String> value) {
        public Applied(MavenOption option, Option<String> value) {
            this.option = option;
            this.value = value;
            Components.nonNull(this);
        }

        public static Applied applied(MavenOption option, Option<String> value) {
            return new Applied(option, value);
        }
    }

    /// One definition: the property it names.
    public record Definition(String name) {
        public Definition(String name) {
            this.name = name;
            Components.nonNull(this);
        }

        public static Definition definition(String name) {
            return new Definition(name);
        }
    }

    /// The command-line options of Maven 3.9.12, one row each (`mvn --help`: 41 rows). `shortForm` is the `-x` spelling when it
    /// has one, `longForm` the `--xyz` spelling, `takesValue` the `<arg>` of the help.
    public enum MavenOption {
        ALSO_MAKE(some("am"), "also-make", false),
        ALSO_MAKE_DEPENDENTS(some("amd"), "also-make-dependents", false),
        BATCH_MODE(some("B"), "batch-mode", false),
        BUILDER(some("b"), "builder", true),
        STRICT_CHECKSUMS(some("C"), "strict-checksums", false),
        LAX_CHECKSUMS(some("c"), "lax-checksums", false),
        COLOR(none(), "color", true),
        CHECK_PLUGIN_UPDATES(some("cpu"), "check-plugin-updates", false),
        DEFINE(some("D"), "define", true),
        ERRORS(some("e"), "errors", false),
        ENCRYPT_MASTER_PASSWORD(some("emp"), "encrypt-master-password", true),
        ENCRYPT_PASSWORD(some("ep"), "encrypt-password", true),
        FILE(some("f"), "file", true),
        FAIL_AT_END(some("fae"), "fail-at-end", false),
        FAIL_FAST(some("ff"), "fail-fast", false),
        FAIL_NEVER(some("fn"), "fail-never", false),
        GLOBAL_SETTINGS(some("gs"), "global-settings", true),
        GLOBAL_TOOLCHAINS(some("gt"), "global-toolchains", true),
        HELP(some("h"), "help", false),
        IGNORE_TRANSITIVE_REPOSITORIES(some("itr"), "ignore-transitive-repositories", false),
        LOG_FILE(some("l"), "log-file", true),
        LEGACY_LOCAL_REPOSITORY(some("llr"), "legacy-local-repository", false),
        NON_RECURSIVE(some("N"), "non-recursive", false),
        NO_PLUGIN_REGISTRY(some("npr"), "no-plugin-registry", false),
        NO_PLUGIN_UPDATES(some("npu"), "no-plugin-updates", false),
        NO_SNAPSHOT_UPDATES(some("nsu"), "no-snapshot-updates", false),
        NO_TRANSFER_PROGRESS(some("ntp"), "no-transfer-progress", false),
        OFFLINE(some("o"), "offline", false),
        ACTIVATE_PROFILES(some("P"), "activate-profiles", true),
        PROJECTS(some("pl"), "projects", true),
        QUIET(some("q"), "quiet", false),
        RAW_STREAMS(none(), "raw-streams", false),
        RESUME_FROM(some("rf"), "resume-from", true),
        SETTINGS(some("s"), "settings", true),
        TOOLCHAINS(some("t"), "toolchains", true),
        THREADS(some("T"), "threads", true),
        UPDATE_SNAPSHOTS(some("U"), "update-snapshots", false),
        UPDATE_PLUGINS(some("up"), "update-plugins", false),
        VERSION(some("v"), "version", false),
        SHOW_VERSION(some("V"), "show-version", false),
        DEBUG(some("X"), "debug", false);
        private final Option<String> shortForm;
        private final String longForm;
        private final boolean takesValue;
        MavenOption(Option<String> shortForm, String longForm, boolean takesValue) {
            this.shortForm = shortForm;
            this.longForm = longForm;
            this.takesValue = takesValue;
        }
        public Option<String> shortForm() {
            return shortForm;
        }
        public String longForm() {
            return longForm;
        }
        public boolean takesValue() {
            return takesValue;
        }
        /// The option written whole, `-x` or `--xyz`, with no value attached.
        static Option<MavenOption> spelled(String token) {
            return Arrays.stream(values())
                         .filter(option -> option.isSpelled(token))
                         .findFirst()
                         .map(Option::some)
                         .orElseGet(Option::none);
        }
        /// The option that takes a value and has it attached to the token: `--projects=m`, and `-Pfast`, `-T1C` for the one-letter
        /// short forms.
        static Option<MavenOption> attached(String token) {
            var equals = token.indexOf('=');

            return token.startsWith("--")
                   ? equals > 0
                     ? spelled(token.substring(0, equals)).filter(MavenOption::takesValue)
                     : none()
                   : token.length() > 2
                     ? spelled(token.substring(0, 2)).filter(MavenOption::takesValue)
                     : none();
        }
        private boolean isSpelled(String token) {
            return token.equals("--" + longForm) || shortForm.map(form -> token.equals("-" + form))
                                                             .or(false);
        }
    }

    /// Every phase of Maven's three lifecycles (clean, default, site).
    private static final Set<String> PHASES = Set.of("pre-clean",
                                                     "clean",
                                                     "post-clean",
                                                     "validate",
                                                     "initialize",
                                                     "generate-sources",
                                                     "process-sources",
                                                     "generate-resources",
                                                     "process-resources",
                                                     "compile",
                                                     "process-classes",
                                                     "generate-test-sources",
                                                     "process-test-sources",
                                                     "generate-test-resources",
                                                     "process-test-resources",
                                                     "test-compile",
                                                     "process-test-classes",
                                                     "test",
                                                     "prepare-package",
                                                     "package",
                                                     "pre-integration-test",
                                                     "integration-test",
                                                     "post-integration-test",
                                                     "verify",
                                                     "install",
                                                     "deploy",
                                                     "pre-site",
                                                     "site",
                                                     "post-site",
                                                     "site-deploy");

    /// The phases that run the tests: each of these phases of the default lifecycle runs `surefire:test`.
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

    public static Arguments arguments(List<String> args) {
        var options = new ArrayList<Applied>();
        var definitions = new ArrayList<Definition>();
        var phases = new ArrayList<String>();
        var goals = new ArrayList<String>();
        var unclassified = new ArrayList<String>();
        var index = 0;

        while (index < args.size()) {
            var token = args.get(index);
            var option = optionOf(token);
            var value = valueOf(args, index, option);

            if (token.startsWith("-")) {
                if (isOption(option, value)) {
                    option.onPresent(row -> options.add(Applied.applied(row, value)));
                    option.filter(MavenOption.DEFINE::equals)
                          .flatMap(define -> value)
                          .onPresent(text -> definitions.add(Definition.definition(propertyName(text))));
                } else {
                    unclassified.add(token);
                }
            } else if (PHASES.contains(token)) {
                phases.add(token);
            } else if (isGoal(token)) {
                goals.add(token);
            } else {
                unclassified.add(token);
            }

            index += valueIsNext(token, option) && value.isPresent()
                     ? 2
                     : 1;
        }

        return new Arguments(List.copyOf(options),
                             List.copyOf(definitions),
                             List.copyOf(phases),
                             List.copyOf(goals),
                             List.copyOf(unclassified));
    }

    /// True when some definition names one of the properties.
    public boolean defines(Set<String> names) {
        return definitions.stream()
                          .anyMatch(definition -> names.contains(definition.name()));
    }

    /// True when every token is an option, an option's value, a phase or a goal.
    public boolean allClassified() {
        return unclassified.isEmpty();
    }

    /// The arguments run the test phase at most once: at most one phase that includes `test`, no test goal beside such a phase,
    /// and no test goal twice. Only phases and goals are read here, never a value.
    public boolean runsTestsAtMostOnce() {
        var testPhases = phases.stream().filter(TEST_PHASES::contains).count();
        var testGoals = goals.stream().flatMap(goal -> testGoal(goal).stream()).toList();

        return testPhases <= 1
               && (testPhases == 0 || testGoals.isEmpty())
               && testGoals.stream()
                           .distinct()
                           .count() == testGoals.size();
    }

    private static Option<MavenOption> optionOf(String token) {
        return token.startsWith("-")
               ? MavenOption.spelled(token).orElse(() -> MavenOption.attached(token))
               : none();
    }

    /// The value is the next token for an option written whole that takes one, else what is attached to the token.
    private static Option<String> valueOf(List<String> args, int index, Option<MavenOption> option) {
        var token = args.get(index);
        var next = index + 1;

        return takesValue(option)
               ? (valueIsNext(token, option)
                  ? next < args.size()
                    ? some(args.get(next))
                    : Option.<String> none()
                  : some(attachedPart(token))).filter(Arguments::isValue)
               : none();
    }

    /// A value is not empty and does not begin with `-`: Maven reads a following `-x` as an option, never as a value.
    private static boolean isValue(String value) {
        return ! value.isEmpty() && !value.startsWith("-");
    }

    private static boolean takesValue(Option<MavenOption> option) {
        return option.map(MavenOption::takesValue)
                     .or(false);
    }

    private static boolean valueIsNext(String token, Option<MavenOption> option) {
        return takesValue(option) && MavenOption.spelled(token).isPresent();
    }

    private static String attachedPart(String token) {
        return token.startsWith("--")
               ? token.substring(token.indexOf('=') + 1)
               : token.substring(2);
    }

    /// An option token is classified when it is in the table and has a value exactly when its row says it takes one.
    private static boolean isOption(Option<MavenOption> option, Option<String> value) {
        return option.isPresent() && takesValue(option) == value.isPresent();
    }

    /// A goal is `prefix:goal`, `groupId:artifactId:goal` or `groupId:artifactId:version:goal`, every part written.
    private static boolean isGoal(String token) {
        var parts = token.split(":", -1);

        return parts.length >= 2
               && parts.length <= 4
               && Arrays.stream(parts).noneMatch(String::isEmpty);
    }

    private static String propertyName(String definition) {
        var equals = definition.indexOf('=');

        return equals < 0
               ? definition
               : definition.substring(0, equals);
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
