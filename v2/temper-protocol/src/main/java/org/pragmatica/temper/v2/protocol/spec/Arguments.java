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
/// The table is Maven 3.9.12's `mvn --help` (the version of the build runner image): name, short and long form, arity. One
/// function, `read`, splits every option token into (row, value), the way the reference (`s1-mvn-split-oracle.txt`, real Maven in
/// the runner image) shows Maven's parser does: the value is the next token (`-pl m`, `--projects m`) or attached (`-pl=m`,
/// `--projects=m`, `-D=n=v`, and `-Pfast`, `-T1C`, `-Dn=v` for the one-letter short forms); a value that itself begins with `-` is
/// refused, as Maven reads it as an option. `-D` and `--define` are options like the others: their values are the definitions, and
/// only definitions are read by the selector and local-repository rules. Only phases and goals are read by the test-once rule and
/// by the rule that a build names one.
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

    /// One option as the split read it: the row of the table, its value (`none` for an option that takes none) and the tokens it
    /// used (the next token is its value: 2).
    public record Applied(MavenOption option, Option<String> value, int tokens) {
        public Applied(MavenOption option, Option<String> value, int tokens) {
            this.option = option;
            this.value = value;
            this.tokens = tokens;
            Components.nonNull(this);
        }

        public static Applied applied(MavenOption option, Option<String> value, int tokens) {
            return new Applied(option, value, tokens);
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
        /// The row whose short form is `name` (`D`, `pl`), written without its dash.
        static Option<MavenOption> byShort(String name) {
            return Arrays.stream(values())
                         .filter(option -> option.shortForm.map(name::equals)
                                                           .or(false))
                         .findFirst()
                         .map(Option::some)
                         .orElseGet(Option::none);
        }
        /// The row whose long form is `name` (`define`), written without its dashes.
        static Option<MavenOption> byLong(String name) {
            return Arrays.stream(values())
                         .filter(option -> option.longForm.equals(name))
                         .findFirst()
                         .map(Option::some)
                         .orElseGet(Option::none);
        }
        private boolean isOneLetter() {
            return shortForm.map(form -> form.length() == 1)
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

    /// The phases that run the integration tests (failsafe where it is bound): `integration-test` and every phase after it.
    private static final Set<String> INTEGRATION_PHASES = Set.of("integration-test",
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
            var applied = read(args, index);

            if (token.startsWith("-")) {
                if (applied.isPresent()) {
                    applied.onPresent(option -> record(option, options, definitions));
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

            index += applied.map(Applied::tokens).or(1);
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

    /// True when the arguments name a phase or a goal: otherwise Maven runs nothing (`-s verify`: `verify` is the settings file).
    public boolean namesPhaseOrGoal() {
        return ! phases.isEmpty() || !goals.isEmpty();
    }

    /// True when every token is an option, an option's value, a phase or a goal.
    public boolean allClassified() {
        return unclassified.isEmpty();
    }

    /// The arguments run tests: they name a phase that includes `test`, or a test goal, in any of its spellings. Reports are written only then.
    public boolean runsTests() {
        return phases.stream()
                     .anyMatch(TEST_PHASES::contains) || goals.stream()
                                                              .anyMatch(goal -> testGoal(goal).isPresent());
    }

    /// The arguments reach the integration tests: a phase from `integration-test` on, or a failsafe goal, in any of its spellings.
    public boolean runsIntegrationTests() {
        return phases.stream()
                     .anyMatch(INTEGRATION_PHASES::contains) || goals.stream()
                                                                     .anyMatch(goal -> testGoal(goal).filter(found -> found.startsWith("failsafe:"))
                                                                                               .isPresent());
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

    private static void record(Applied applied, List<Applied> options, List<Definition> definitions) {
        options.add(applied);
        if (applied.option() == MavenOption.DEFINE) {
            applied.value().onPresent(text -> definitions.add(Definition.definition(propertyName(text))));
        }
    }

    /// THE split of a token into option and value, used for every row: Maven's command-line parser as the reference
    /// (`s1-mvn-split-oracle.txt`) shows it. `--long`, `-x`, `-pl` take the next token; `--long=v`, `-x=v`, `-pl=v` the part after
    /// the first `=`; `-Ov` the rest of the token for a one-letter row only (`-plzz` is refused by Maven), and `-Dn=v` is a define
    /// of `n=v`. `none` when the token is no option, or an option without the value its row asks for (or with one it does not).
    private static Option<Applied> read(List<String> args, int index) {
        var token = args.get(index);
        var next = index + 1 < args.size()
                   ? some(args.get(index + 1))
                   : Option.<String> none();

        return token.startsWith("--")
               ? readLong(token, next)
               : token.startsWith("-")
                 ? readShort(token.substring(1), next)
                 : none();
    }

    private static Option<Applied> readLong(String token, Option<String> next) {
        var equals = token.indexOf('=');

        return equals < 0
               ? whole(MavenOption.byLong(token.substring(2)),
                       next)
               : attached(MavenOption.byLong(token.substring(2, equals)),
                          token.substring(equals + 1));
    }

    private static Option<Applied> readShort(String body, Option<String> next) {
        var equals = body.indexOf('=');

        return equals < 0
               ? readShortWhole(body, next)
               : readShortEquals(body.substring(0, equals), body.substring(equals + 1));
    }

    /// `-x`, `-pl` whole, else `-Ov`: a one-letter row that takes a value, with the rest of the token its value.
    private static Option<Applied> readShortWhole(String body, Option<String> next) {
        var whole = MavenOption.byShort(body);

        return whole.isPresent()
               ? whole(whole, next)
               : oneLetterRow(body).flatMap(row -> attached(some(row), body.substring(1)));
    }

    /// `-x=v` and `-pl=v` (the head names a row), else `-Ov` whose value has an `=` inside: `-Dn=v`, and `-Pa=b` (Maven reads the
    /// profile `a=b`).
    private static Option<Applied> readShortEquals(String head, String tail) {
        var row = MavenOption.byShort(head);

        return row.isPresent()
               ? attached(row, tail)
               : oneLetterRow(head).flatMap(one -> attached(some(one), head.substring(1) + "=" + tail));
    }

    private static Option<MavenOption> oneLetterRow(String body) {
        return body.length() > 1
               ? MavenOption.byShort(body.substring(0, 1))
                            .filter(MavenOption::takesValue)
                            .filter(MavenOption::isOneLetter)
               : none();
    }

    /// The option written whole: a row that takes a value takes the next token, a row that takes none takes nothing.
    private static Option<Applied> whole(Option<MavenOption> option, Option<String> next) {
        return option.flatMap(row -> row.takesValue()
                                     ? checked(row, next).map(value -> Applied.applied(row, some(value), 2))
                                     : some(Applied.applied(row, none(), 1)));
    }

    /// The value is part of the token: `--long=v`, `-S=v`, `-Sv`, `-Dn=v`. A row that takes no value has none attached.
    private static Option<Applied> attached(Option<MavenOption> option, String text) {
        return option.filter(MavenOption::takesValue)
                     .flatMap(row -> checked(row,
                                             some(text)).map(value -> Applied.applied(row,
                                                                                      some(value),
                                                                                      1)));
    }

    /// A value is not empty and does not begin with `-` (Maven reads a following `-x` as an option, never as a value), and the
    /// value of a define names a property.
    private static Option<String> checked(MavenOption row, Option<String> value) {
        return value.filter(text -> !text.isEmpty() && !text.startsWith("-"))
                    .filter(text -> row != MavenOption.DEFINE || !text.startsWith("="));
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
