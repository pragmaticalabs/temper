package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// Which JUnit tags a module's build files exclude, per test plugin: the nearest `<excludedGroups>` of the plugin in the module's
/// pom chain (build, pluginManagement and profiles), `${...}` resolved from the nearest `<properties>`. A value that cannot be
/// resolved excludes nothing. Which profiles a build activates is not evaluated.
record Exclusions(Plugin surefire, Plugin failsafe) {
    static final String SUREFIRE = "surefire";
    static final String FAILSAFE = "failsafe";
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^}]*)}");
    private static final int DEPTH = 8;

    private static Exclusions exclusions(Plugin surefire, Plugin failsafe) {
        return new Exclusions(surefire, failsafe);
    }

    static Exclusions exclusions(Reactor reactor, String module) {
        var chain = Option.option(reactor.modules().get(module))
                          .map(pom -> reactor.lineage(pom)
                                             .toList())
                          .or(List.of());

        return exclusions(plugin(chain, SUREFIRE), plugin(chain, FAILSAFE));
    }

    private static Plugin plugin(List<Pom> chain, String name) {
        var artifact = "maven-" + name + "-plugin";
        var written = setting(chain, artifact, "excludedGroups");
        var value = written.flatMap(text -> resolved(chain, text, DEPTH));
        var tags = value.map(Exclusions::listed).or(List.of());
        var skipped = setting(chain, artifact, "skip").flatMap(text -> resolved(chain, text, DEPTH))
                             .map("true"::equals)
                             .or(false);
        var declared = chain.stream()
                            .anyMatch(pom -> scopes(pom).flatMap(scope -> scope.path("build", "plugins", "plugin"))
                                                   .anyMatch(node -> node.textOf("artifactId")
                                                                         .equals(artifact)));
        var unresolved = written.filter(_ -> value.isEmpty());

        return Plugin.plugin(name, written, tags, unresolved, skipped, declared);
    }

    private static Stream<XmlNode> scopes(Pom pom) {
        return Stream.concat(Stream.of(pom.project()),
                             pom.project().path("profiles", "profile"));
    }

    /// The nearest text of a configuration element of the plugin: of one pom, `build/plugins` before `pluginManagement`,
    /// the project before its profiles.
    private static Option<String> setting(List<Pom> chain, String artifact, String element) {
        return Option.from(chain.stream()
                                .flatMap(pom -> scopes(pom).flatMap(scope -> Stream.concat(scope.path("build",
                                                                                                      "plugins",
                                                                                                      "plugin"),
                                                                                           scope.path("build",
                                                                                                      "pluginManagement",
                                                                                                      "plugins",
                                                                                                      "plugin"))))
                                .filter(node -> node.textOf("artifactId")
                                                    .equals(artifact))
                                .flatMap(node -> Stream.concat(node.path("configuration", element),
                                                               node.path("executions",
                                                                         "execution",
                                                                         "configuration",
                                                                         element)))
                                .map(XmlNode::text)
                                .findFirst());
    }

    private static Option<String> resolved(List<Pom> chain, String text, int depth) {
        var found = PROPERTY.matcher(text);

        if (!found.find()) {
            return Option.some(text);
        }

        return Option.some(found.group(1))
                     .filter(_ -> depth > 0)
                     .flatMap(name -> property(chain, name))
                     .flatMap(value -> resolved(chain,
                                                text.replace(found.group(),
                                                             value),
                                                depth - 1));
    }

    private static Option<String> property(List<Pom> chain, String name) {
        return Option.from(chain.stream()
                                .flatMap(pom -> pom.project()
                                                   .path("properties", name))
                                .map(XmlNode::text)
                                .findFirst());
    }

    private static List<String> listed(String value) {
        return Stream.of(value.split(","))
                     .map(String::strip)
                     .filter(tag -> !tag.isEmpty())
                     .toList();
    }

    /// The plugin that runs a class of that name: failsafe for `*IT`, `IT*` and `*ITCase`, and for every class where surefire is
    /// set to skip.
    Plugin running(String name) {
        return surefire.skipped() || name.endsWith("IT") || name.startsWith("IT") || name.endsWith("ITCase")
               ? failsafe
               : surefire;
    }

    Stream<Plugin> plugins() {
        return Stream.of(surefire, failsafe);
    }

    /// `written` is the element's text as it stands, `tags` what it resolves to, `unresolved` the text that does not resolve.
    record Plugin(String name,
                  Option<String> written,
                  List<String> tags,
                  Option<String> unresolved,
                  boolean skipped,
                  boolean declared) {
        static Plugin plugin(String name,
                             Option<String> written,
                             List<String> tags,
                             Option<String> unresolved,
                             boolean skipped,
                             boolean declared) {
            return new Plugin(name, written, List.copyOf(tags), unresolved, skipped, declared);
        }

        String property() {
            return name + ".excludedGroups";
        }

        /// Whether `-D<name>.excludedGroups` replaces what the build file says.
        boolean takesArgument() {
            return written.map(("${" + property() + "}")::equals)
                          .or(false) && unresolved.isEmpty();
        }
    }
}
