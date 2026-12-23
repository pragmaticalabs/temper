package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// Which classes of a module a job's test plugins leave out, and by what: `<skip>`, `<skipTests>`, `<skipITs>` (or their
/// properties), `<includes>`, `<excludes>` and the excluded JUnit tags, read for the arguments the job runs with. Every other
/// setting that selects classes is a `doubt`: nothing is applied for it and the plan says so.
///
/// A class is failsafe's by an `*IT` name and surefire's otherwise; where its own plugin does not run it, the other does when its
/// patterns take it. `<excludedGroups>` is the nearest one of the plugin, profiles included.
///
/// Limits, none of which is printed: `combine.self` on a whole `<configuration>`; a profile that only the host's `settings.xml`
/// names; a property that a profile changes under a name of the pom's own; user properties that stand in
/// for a setting, such as `surefire.includesFile` or `surefire.skip`.
record Exclusions(Plugin surefire, Plugin failsafe, boolean verifies, List<String> doubts) {
    static final String SUREFIRE = "surefire";
    static final String FAILSAFE = "failsafe";
    private static final String NOT_KNOWN = " (not known whether the command activates it)";
    private static final Pattern EXPRESSION = Pattern.compile("[&|!()]");

    private static final Pattern UNDERSTOOD = Pattern.compile("(?:(?:\\*\\*|[A-Za-z0-9_$*?]+)/)+[A-Za-z0-9_$*?]+\\.(?:java|class)"
                                                             + "|\\*\\*/[A-Za-z0-9_*?]*\\$[A-Za-z0-9_$*?]*");

    private static final Pattern SUFFIX = Pattern.compile("\\.(?:java|class)$");
    private static final List<String> BOOLEANS = List.of("skip", "skipTests", "skipITs");

    private static final List<String> UNREAD = List.of("groups",
                                                       "test",
                                                       "includesFile",
                                                       "excludesFile",
                                                       "suiteXmlFiles",
                                                       "skipExec");

    private static final List<String> SELECTING = Stream.of(BOOLEANS,
                                                            List.of("includes", "excludes", "excludedGroups"),
                                                            UNREAD)
                                                        .flatMap(List::stream)
                                                        .toList();

    private static Exclusions exclusions(Plugin surefire, Plugin failsafe, boolean verifies, List<String> doubts) {
        return new Exclusions(surefire, failsafe, verifies, List.copyOf(doubts));
    }

    static Exclusions exclusions(Reactor reactor, ProveFile file, String module) {
        var chain = Option.option(reactor.modules().get(module))
                          .map(pom -> reactor.lineage(pom)
                                             .toList())
                          .or(List.of());
        var rule = file.rule(module);
        var settings = PomSettings.pomSettings(chain,
                                               command(reactor,
                                                       module,
                                                       rule.flatMap(ProveFile.ModuleRule::arguments)
                                                           .or(file.arguments())));
        var surefire = plugin(settings, SUREFIRE);
        var failsafe = plugin(settings, FAILSAFE);
        var doubts = Stream.of(doubts(settings, surefire),
                               failsafe.declared()
                               ? doubts(settings, failsafe)
                               : Stream.<String> empty(),
                               doubts(settings))
                           .flatMap(found -> found)
                           .distinct()
                           .toList();

        return exclusions(surefire,
                          failsafe,
                          rule.flatMap(ProveFile.ModuleRule::goal).or("verify").equals("verify"),
                          doubts);
    }

    /// The words of the module's build that say which profiles are active: those of `.mvn/maven.config`, the arguments passed, and
    /// the profiles the job names to reach the module.
    private static List<String> command(Reactor reactor, String module, List<String> passed) {
        var required = reactor.profiles().getOrDefault(module, List.of()).stream().map(profile -> "-P" + profile);

        return Stream.of(reactor.config().stream(),
                         passed.stream(),
                         required)
                     .flatMap(words -> words)
                     .toList();
    }

    private static String artifact(String name) {
        return "maven-" + name + "-plugin";
    }

    private static Plugin plugin(PomSettings settings, String name) {
        var written = settings.nearest(artifact(name), "excludedGroups");
        var diverging = differs(settings, name, "excludedGroups");
        var value = written.flatMap(settings::resolved).filter(_ -> !diverging);
        var unresolved = written.filter(_ -> !diverging && value.isEmpty());

        return Plugin.plugin(name,
                             written,
                             settings.nearestUnsettled(artifact(name), "excludedGroups"),
                             value.map(Exclusions::listed).or(List.of()),
                             unresolved,
                             diverging,
                             skippedBy(settings, name),
                             settings.declares(artifact(name)),
                             included(settings, name),
                             read(settings, name, "excludes").stream().filter(Exclusions::understood).toList());
    }

    /// An include that is not understood makes every class a candidate.
    private static List<String> included(PomSettings settings, String name) {
        var written = read(settings, name, "includes");

        return written.stream()
                      .allMatch(Exclusions::understood)
               ? written
               : List.of("**");
    }

    private static boolean understood(String pattern) {
        return UNDERSTOOD.matcher(pattern).matches();
    }

    private static boolean differs(PomSettings settings, String name, String element) {
        var shared = settings.configured(artifact(name), element).map(settings::value).or("");
        var each = settings.executions(artifact(name),
                                       element)
                           .stream()
                           .map(found -> found.map(settings::value)
                                              .or(""))
                           .distinct()
                           .toList();

        return each.size() > 1 || !shared.isEmpty() && each.stream()
                                                           .anyMatch(found -> !found.equals(shared));
    }

    /// The items the plugin runs with; none where its executions do not agree.
    private static List<String> read(PomSettings settings, String name, String element) {
        if (differs(settings, name, element)) {
            return List.of();
        }

        return Option.from(settings.executions(artifact(name),
                                               element).stream().findFirst())
                     .or(() -> settings.configured(artifact(name),
                                                   element))
                     .map(settings::items)
                     .or(List.of());
    }

    private static Option<String> skippedBy(PomSettings settings, String name) {
        var byElement = name.equals(FAILSAFE)
                        ? Stream.of(skipped(settings, name, "skip", "maven.test.skip"),
                                    skipped(settings, name, "skipTests", "skipTests"),
                                    skipped(settings, name, "skipITs", "skipITs"))
                        : Stream.of(skipped(settings, name, "skip", "maven.test.skip"),
                                    skipped(settings, name, "skipTests", "skipTests"));

        return Option.from(byElement.flatMap(Option::stream).findFirst());
    }

    /// A written element wins over the property that stands for it.
    private static Option<String> skipped(PomSettings settings, String name, String element, String property) {
        var written = String.join("", read(settings, name, element));

        if (written.isEmpty()) {
            return settings.property(property)
                           .map(settings::lenient)
                           .filter("true"::equalsIgnoreCase)
                           .map(_ -> property + "=true");
        }

        return Option.some("<" + element + ">true</" + element + ">").filter(_ -> written.equalsIgnoreCase("true"));
    }

    private static Stream<String> doubts(PomSettings settings, Plugin plugin) {
        var name = plugin.name();
        var differing = SELECTING.stream()
                                 .filter(element -> differs(settings, name, element))
                                 .map(element -> name + " <" + element + "> differs between executions");
        var unread = UNREAD.stream().flatMap(element -> unread(settings, name, element));
        var expression = plugin.tags().stream().anyMatch(tag -> EXPRESSION.matcher(tag).find())
                         ? Stream.of(name + " <excludedGroups> " + String.join(",", plugin.tags()))
                         : Stream.<String> empty();
        var patterns = Stream.of("includes", "excludes").flatMap(element -> read(settings, name, element).stream()
                                                                                .filter(pattern -> !understood(pattern))
                                                                                .map(pattern -> name
                                                                                               + " <" + element
                                                                                               + "> " + pattern));
        var profiled = SELECTING.stream().flatMap(element -> profiled(settings, plugin, element));

        return Stream.of(differing, expression, unread, patterns, profiled).flatMap(found -> found);
    }

    private static Stream<String> unread(PomSettings settings, String name, String element) {
        var value = String.join(", ", read(settings, name, element));

        return Stream.of(value)
                     .filter(found -> !found.isEmpty()
                                      && !(element.equals("skipExec") && found.equals("false")))
                     .map(found -> name + " <" + element + "> " + found);
    }

    /// A profile's setting that is not the one read here.
    private static Stream<String> profiled(PomSettings settings, Plugin plugin, String element) {
        var applied = element.equals("excludedGroups")
                      ? plugin.written().map(settings::lenient).or("")
                      : String.join(", ", read(settings, plugin.name(), element));

        return settings.profiled(artifact(plugin.name()),
                                 element)
                       .filter(found -> news(element,
                                             settings.value(found.getValue()),
                                             applied))
                       .flatMap(found -> line(settings,
                                              found.getKey(),
                                              plugin.name() + " <" + element + "> in profile "));
    }

    /// The line about a setting of a profile, nothing where the command cannot activate that profile.
    private static Stream<String> line(PomSettings settings, XmlNode profile, String before) {
        var line = before + profile.textOf("id");

        return switch (settings.activation(profile)) {
            case ACTIVE -> Stream.of(line);
            case UNKNOWN -> Stream.of(line + NOT_KNOWN);
            case INACTIVE -> Stream.empty();
        };
    }

    private static boolean news(String element, String profiled, String applied) {
        if (BOOLEANS.contains(element) || element.equals("skipExec")) {
            return profiled.equalsIgnoreCase("true") && !applied.equalsIgnoreCase("true");
        }

        return ! profiled.isEmpty() && !profiled.equals(applied);
    }

    /// The user properties that select classes without a plugin element.
    private static Stream<String> doubts(PomSettings settings) {
        var selecting = List.of("groups", "excludedGroups", "test", "it.test");
        var skipping = List.of("skipTests", "skipITs", "maven.test.skip");
        var set = selecting.stream()
                           .filter(name -> !settings.property(name)
                                                    .map(settings::lenient)
                                                    .or("")
                                                    .isEmpty())
                           .map(name -> "property " + name);
        var selected = selecting.stream()
                                .flatMap(name -> settings.profileProperties(name)
                                                         .filter(found -> !found.getValue()
                                                                                .isEmpty())
                                                         .flatMap(found -> line(settings,
                                                                                found.getKey(),
                                                                                "property " + name + " in profile ")));
        var skipped = skipping.stream()
                              .flatMap(name -> settings.profileProperties(name)
                                                       .filter(found -> news("skip",
                                                                             found.getValue(),
                                                                             settings.property(name).or("")))
                                                       .filter(found -> !settings.profiles()
                                                                                 .contains(found.getKey().textOf("id")))
                                                       .flatMap(found -> line(settings,
                                                                              found.getKey(),
                                                                              "property " + name + " in profile ")));

        return Stream.of(set, selected, skipped).flatMap(found -> found);
    }

    private static List<String> listed(String value) {
        return Stream.of(value.split(","))
                     .map(String::strip)
                     .filter(tag -> !tag.isEmpty())
                     .toList();
    }

    /// What happens to the class whose class file has that path under the test classes, without its suffix.
    Run run(String path) {
        var simple = path.substring(path.lastIndexOf('/') + 1);
        var integration = simple.endsWith("IT") || simple.startsWith("IT") || simple.endsWith("ITCase");
        var natural = integration
                      ? failsafe
                      : surefire;
        var other = integration
                    ? surefire
                    : failsafe;

        if (usable(natural) && natural.runs(path)) {
            return Run.run(Option.none(), natural);
        }

        if (usable(other) && other.runs(path)) {
            return Run.run(Option.none(), other);
        }

        var meant = natural.skippedBy().isPresent() && usable(other) && matching(other.includes(), path).isPresent()
                    ? other
                    : natural;

        return Run.run(Option.some(reason(meant, path)), natural);
    }

    /// Why no run takes the class: a plugin the build never reaches is said first, then what it is set to.
    private String reason(Plugin plugin, String path) {
        if (usable(plugin)) {
            return plugin.name() + " " + plugin.blocker(path);
        }

        return plugin.name() + (verifies
                                ? ": not declared"
                                : ": goal test does not reach it");
    }

    /// Whether the goal reaches the plugin at all.
    boolean usable(Plugin plugin) {
        return plugin.name()
                     .equals(SUREFIRE) || verifies && plugin.declared();
    }

    Stream<Plugin> plugins() {
        return Stream.of(surefire, failsafe);
    }

    private static Option<String> matching(List<String> patterns, String path) {
        return Option.from(patterns.stream()
                                   .filter(pattern -> Glob.matches(SUFFIX.matcher(pattern).replaceAll(""),
                                                                   path))
                                   .findFirst());
    }

    /// `leftOut` is the plugin and setting that leave the class out, `tags` the excluded tags of the plugin that runs it,
    /// `unsettled` the profile they are written in when it is not known whether it is active.
    record Run(Option<String> leftOut, List<String> tags, Option<String> unsettled) {
        static Run run(Option<String> leftOut, Plugin plugin) {
            return new Run(leftOut, plugin.tags(), plugin.unsettled());
        }
    }

    /// `written` is the `excludedGroups` element's text as it stands, `unsettled` the profile it stands in when it is not known
    /// whether that is active, `tags` what it resolves to, `unresolved` the text that does
    /// not resolve, `diverging` that executions differ in it. No `includes` means the plugin's own patterns.
    record Plugin(String name,
                  Option<String> written,
                  Option<String> unsettled,
                  List<String> tags,
                  Option<String> unresolved,
                  boolean diverging,
                  Option<String> skippedBy,
                  boolean declared,
                  List<String> includes,
                  List<String> excludes) {
        static Plugin plugin(String name,
                             Option<String> written,
                             Option<String> unsettled,
                             List<String> tags,
                             Option<String> unresolved,
                             boolean diverging,
                             Option<String> skippedBy,
                             boolean declared,
                             List<String> includes,
                             List<String> excludes) {
            return new Plugin(name,
                              written,
                              unsettled,
                              List.copyOf(tags),
                              unresolved,
                              diverging,
                              skippedBy,
                              declared,
                              List.copyOf(includes),
                              List.copyOf(excludes));
        }

        String property() {
            return name + ".excludedGroups";
        }

        /// Whether `-D<name>.excludedGroups` replaces what the build file says.
        boolean takesArgument() {
            return written.map(("${" + property() + "}")::equals)
                          .or(false)
                   && unresolved.isEmpty()
                   && !diverging;
        }

        private boolean runs(String path) {
            var taken = includes.isEmpty()
                        ? defaults()
                        : includes;

            return skippedBy.isEmpty()
                   && matching(taken, path).isPresent()
                   && matching(excludes, path).isEmpty();
        }

        private List<String> defaults() {
            return name.equals(SUREFIRE)
                   ? List.of("**/Test*", "**/*Test", "**/*Tests", "**/*TestCase")
                   : List.of("**/IT*", "**/*IT", "**/*ITCase");
        }

        /// Why `runs` is false.
        private String blocker(String path) {
            return skippedBy.orElse(() -> matching(excludes, path).map(pattern -> "<excludes> " + pattern))
                            .or("<includes>");
        }
    }
}
