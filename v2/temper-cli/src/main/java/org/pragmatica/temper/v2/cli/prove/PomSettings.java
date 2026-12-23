package org.pragmatica.temper.v2.cli.prove;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// What a module's pom chain (nearest first) says once a job's arguments are given: properties (`-D` of the job, then those of the
/// profiles `-P` names, then the projects') and plugin configuration merged as Maven merges it (`combine.children`,
/// `combine.self`, else element by element in order). Profiles' plugin configuration is not merged: it is listed apart.
record PomSettings(List<Pom> chain, Map<String, String> defined, List<String> profiles) {
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^}]*)}");
    private static final List<String> BUILT_IN = List.of("env.", "project.", "settings.", "session.");
    private static final int DEPTH = 8;

    static PomSettings pomSettings(List<Pom> chain, List<String> arguments) {
        var defined = values(arguments, "-D", "--define").map(word -> word.split("=", 2))
                            .collect(Collectors.toMap(word -> word[0],
                                                      word -> word.length > 1
                                                              ? word[1]
                                                              : "true",
                                                      (_, later) -> later));
        var profiles = values(arguments, "-P", "--activate-profiles").flatMap(word -> Stream.of(word.split(",")))
                             .map(PomSettings::named)
                             .toList();

        return new PomSettings(chain, defined, profiles);
    }

    /// A `-P` word as an id, or `!id` where it switches the profile off.
    private static String named(String word) {
        var id = word.strip().replaceFirst("^-", "!").replace("?", "");

        return id.startsWith("+")
               ? id.substring(1)
               : id;
    }

    /// Whether the command built from these arguments activates the profile. `ACTIVE` and `INACTIVE` are said only where the
    /// arguments settle it; a property the command does not set, `activeByDefault`, `jdk`, `os` and `file` are `UNKNOWN`.
    ///
    /// Guess: a profile that only the host's `settings.xml` names is not seen, so it counts by its `<activation>` alone.
    Activation activation(XmlNode profile) {
        var id = profile.textOf("id");

        if (profiles.contains("!" + id)) {
            return Activation.INACTIVE;
        }

        if (profiles.contains(id)) {
            return Activation.ACTIVE;
        }

        return together(profile.path("activation")
                               .flatMap(node -> node.children()
                                                    .stream())
                               .filter(node -> !(node.name()
                                                     .equals("activeByDefault") && !node.text()
                                                                                        .strip()
                                                                                        .equals("true")))
                               .map(this::condition)
                               .toList());
    }

    /// Every condition of an activation has to hold; a profile without one is never activated by itself.
    private static Activation together(List<Activation> conditions) {
        if (conditions.isEmpty() || conditions.contains(Activation.INACTIVE)) {
            return Activation.INACTIVE;
        }

        return conditions.contains(Activation.UNKNOWN)
               ? Activation.UNKNOWN
               : Activation.ACTIVE;
    }

    private Activation condition(XmlNode condition) {
        if (!condition.name().equals("property")) {
            return Activation.UNKNOWN;
        }

        var name = condition.textOf("name").strip();
        var absent = name.startsWith("!");
        var set = Option.option(defined.get(absent
                                            ? name.substring(1)
                                            : name));
        var wanted = condition.textOf("value").strip();

        return set.map(value -> met(!absent && matches(wanted, value)))
                  .or(Activation.UNKNOWN);
    }

    private static boolean matches(String wanted, String value) {
        if (wanted.startsWith("!")) {
            return ! wanted.substring(1)
                           .equals(value);
        }

        return wanted.isEmpty() || wanted.equals(value);
    }

    private static Activation met(boolean holds) {
        return holds
               ? Activation.ACTIVE
               : Activation.INACTIVE;
    }

    private static Stream<String> values(List<String> words, String option, String longOption) {
        return IntStream.range(0,
                               words.size())
                        .mapToObj(index -> value(words, index, option, longOption))
                        .flatMap(Option::stream);
    }

    private static Option<String> value(List<String> words, int index, String option, String longOption) {
        var word = words.get(index);

        if (word.equals(option) || word.equals(longOption)) {
            return Option.from(words.stream().skip(index + 1L).findFirst());
        }

        if (word.startsWith(longOption + "=")) {
            return Option.some(word.substring(longOption.length() + 1));
        }

        return Option.some(word)
                     .filter(found -> found.startsWith(option))
                     .map(found -> found.substring(option.length()));
    }

    Option<String> property(String name) {
        return Option.option(defined.get(name))
                     .orElse(() -> first(chain.stream()
                                              .flatMap(pom -> profiles(pom).filter(profile -> profiles.contains(profile.textOf("id"))))
                                              .flatMap(profile -> profile.path("properties", name))))
                     .orElse(() -> first(chain.stream().flatMap(pom -> pom.project()
                                                                          .path("properties", name))));
    }

    private static Option<String> first(Stream<XmlNode> nodes) {
        return Option.from(nodes.map(XmlNode::text).findFirst());
    }

    /// The text with every `${...}` replaced, empty when one of them has no value.
    Option<String> resolved(String text) {
        return resolved(text, DEPTH);
    }

    private Option<String> resolved(String text, int depth) {
        var found = PROPERTY.matcher(text);

        if (!found.find()) {
            return Option.some(text);
        }

        return Option.some(found.group(1))
                     .filter(_ -> depth > 0)
                     .flatMap(this::property)
                     .flatMap(value -> resolved(text.replace(found.group(),
                                                             value),
                                                depth - 1));
    }

    /// As Maven hands a value to a plugin: a lone property that nothing sets is no value; any other text that does not resolve
    /// stays as it is.
    String lenient(String text) {
        return resolved(text).or(() -> unset(text));
    }

    private static String unset(String text) {
        var lone = PROPERTY.matcher(text);

        return lone.matches() && BUILT_IN.stream().noneMatch(prefix -> lone.group(1)
                                                                           .startsWith(prefix))
               ? ""
               : text;
    }

    /// The text of an element, its items joined.
    String value(XmlNode node) {
        return String.join(", ", items(node));
    }

    List<String> items(XmlNode node) {
        var written = node.children().isEmpty()
                      ? Stream.of(node)
                      : node.children().stream();

        return written.map(XmlNode::text)
                      .map(this::lenient)
                      .filter(text -> !text.isEmpty())
                      .toList();
    }

    boolean declares(String artifact) {
        return chain.stream()
                    .flatMap(PomSettings::scopes)
                    .flatMap(scope -> scope.path("build", "plugins", "plugin"))
                    .anyMatch(node -> node.textOf("artifactId")
                                          .equals(artifact));
    }

    /// The plugin's configuration element of that name outside profiles and executions.
    Option<XmlNode> configured(String artifact, String element) {
        return merged(declarations(artifact).flatMap(node -> node.path("configuration", element)));
    }

    /// The element as each execution of the plugin sees it; a plugin that declares none has none.
    List<Option<XmlNode>> executions(String artifact, String element) {
        var shared = configured(artifact, element);
        var byId = declarations(artifact).flatMap(node -> node.path("executions", "execution"))
                               .collect(Collectors.groupingBy(node -> node.textOf("id"),
                                                              LinkedHashMap::new,
                                                              Collectors.toList()));

        return byId.values()
                   .stream()
                   .map(same -> merged(Stream.concat(same.stream().flatMap(node -> node.path("configuration", element)),
                                                     shared.stream())))
                   .toList();
    }

    /// The element as profiles write it, with the profile. A profile is part of its own pom before inheritance, so one of a
    /// parent says nothing where a nearer pom writes the element without appending to it.
    Stream<Map.Entry<XmlNode, XmlNode>> profiled(String artifact, String element) {
        return IntStream.range(0,
                               chain.size())
                        .filter(index -> !written(chain.subList(0, index),
                                                  artifact,
                                                  element))
                        .mapToObj(chain::get)
                        .flatMap(PomSettings::profiles)
                        .flatMap(profile -> plugins(profile, artifact).flatMap(node -> elements(node, element))
                                                   .map(found -> Map.entry(profile, found)));
    }

    private static boolean written(List<Pom> nearer, String artifact, String element) {
        return nearer.stream()
                     .flatMap(pom -> plugins(pom.project(),
                                             artifact))
                     .flatMap(node -> elements(node, element))
                     .anyMatch(found -> !"append".equals(found.attributes().get("combine.children")));
    }

    private static Stream<XmlNode> elements(XmlNode plugin, String element) {
        return Stream.concat(plugin.path("configuration", element),
                             plugin.path("executions", "execution", "configuration", element));
    }

    /// The first text of the element in the plugin's declarations, profiles and executions included: of one pom, `build/plugins`
    /// before `pluginManagement`, the project before its profiles. A profile the command cannot activate is left out.
    Option<String> nearest(String artifact, String element) {
        return nearestIn(artifact, element).map(Map.Entry::getValue);
    }

    /// The profile that text stands in, where it is not known whether the command activates it.
    Option<String> nearestUnsettled(String artifact, String element) {
        return nearestIn(artifact, element).map(Map.Entry::getKey)
                        .filter(scope -> scope.name()
                                              .equals("profile"))
                        .filter(profile -> activation(profile) == Activation.UNKNOWN)
                        .map(profile -> profile.textOf("id"));
    }

    private Option<Map.Entry<XmlNode, String>> nearestIn(String artifact, String element) {
        return Option.from(chain.stream()
                                .flatMap(this::possible)
                                .flatMap(scope -> plugins(scope, artifact).flatMap(node -> elements(node, element))
                                                         .map(found -> Map.entry(scope,
                                                                                 found.text())))
                                .findFirst());
    }

    /// The properties of that name that profiles set and the arguments do not choose, with the profile.
    Stream<Map.Entry<XmlNode, String>> profileProperties(String name) {
        return chain.stream()
                    .flatMap(PomSettings::profiles)
                    .flatMap(profile -> profile.path("properties", name)
                                               .map(node -> Map.entry(profile,
                                                                      lenient(node.text()))));
    }

    private Stream<XmlNode> declarations(String artifact) {
        return chain.stream()
                    .flatMap(pom -> plugins(pom.project(),
                                            artifact));
    }

    private static Stream<XmlNode> plugins(XmlNode scope, String artifact) {
        return Stream.concat(scope.path("build", "plugins", "plugin"),
                             scope.path("build", "pluginManagement", "plugins", "plugin"))
                     .filter(node -> node.textOf("artifactId")
                                         .equals(artifact));
    }

    private static Stream<XmlNode> profiles(Pom pom) {
        return pom.project()
                  .path("profiles", "profile");
    }

    private static Stream<XmlNode> scopes(Pom pom) {
        return Stream.concat(Stream.of(pom.project()),
                             profiles(pom));
    }

    private Stream<XmlNode> possible(Pom pom) {
        return Stream.concat(Stream.of(pom.project()),
                             profiles(pom).filter(profile -> activation(profile) != Activation.INACTIVE));
    }

    /// The dominant element first.
    private static Option<XmlNode> merged(Stream<XmlNode> nodes) {
        return Option.from(nodes.reduce(PomSettings::merged));
    }

    private static XmlNode merged(XmlNode dominant, XmlNode recessive) {
        if ("override".equals(dominant.attributes().get("combine.self"))) {
            return dominant;
        }

        var children = "append".equals(dominant.attributes().get("combine.children"))
                       ? Stream.concat(recessive.children().stream(),
                                       dominant.children().stream())
                       : Stream.concat(dominant.children().stream(),
                                       recessive.children().stream().skip(dominant.children().size()));

        return XmlNode.xmlNode(dominant.name(),
                               dominant.attributes(),
                               dominant.text().isEmpty()
                               ? recessive.text()
                               : dominant.text(),
                               children.toList());
    }

    enum Activation {
        ACTIVE,
        INACTIVE,
        UNKNOWN
    }
}
