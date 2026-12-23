package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.regex.Pattern;
import java.util.Set;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// One pom of the repository: where it is, what it is called, its parent and what it declares.
/// Declarations count from the project and every profile. `dependencyManagement` and `pluginManagement` entries are not uses,
/// except an imported BOM and the managed additions to a plugin that is in use.
record Pom(String file, Coordinate coordinate, Option<Coordinate> parent, XmlNode project) {
    private static final Set<String> UNUSED = Set.of("dependencyManagement",
                                                     "pluginManagement",
                                                     "exclusions",
                                                     "exclusion");

    private static final Pattern WRITTEN = Pattern.compile("([\\w.${}-]+):([\\w.${}-]+):[\\w.${}:-]+");

    static Pom pom(String file, XmlNode project) {
        var parent = Option.from(project.children("parent").findFirst()).map(node -> Coordinate.coordinate(node.textOf("groupId"),
                                                                                                           node.textOf("artifactId")));
        var group = project.textOf("groupId").isEmpty()
                    ? parent.map(Coordinate::group).or("")
                    : project.textOf("groupId");

        return new Pom(file,
                       Coordinate.coordinate(group, project.textOf("artifactId")),
                       parent,
                       project);
    }

    String directory() {
        return RepoPaths.directory(file);
    }

    /// The `<parent><relativePath>`, `../pom.xml` when absent; empty when the pom declares it empty.
    Option<String> parentPath() {
        return Option.from(project.children("parent").findFirst())
                     .map(node -> node.children("relativePath")
                                      .findFirst()
                                      .map(XmlNode::text)
                                      .orElse("../pom.xml"))
                     .filter(path -> !path.isEmpty());
    }

    private Stream<XmlNode> scopes() {
        return Stream.concat(Stream.of(project), project.path("profiles", "profile"));
    }

    Stream<String> moduleEntries() {
        return scopes().flatMap(scope -> scope.path("modules", "module"))
                     .map(XmlNode::text);
    }

    boolean aggregates() {
        return moduleEntries().findAny()
                            .isPresent();
    }

    /// The coordinate the artifact goes by, its built-in properties resolved; a property that stays makes it doubtful.
    Coordinate ownCoordinate() {
        return coordinate.in(coordinate,
                             parent.map(Coordinate::group).or(""));
    }

    /// Every coordinate some element of the pom names outside the two management sections, exclusions apart: each counts as a use.
    /// From a parent, a plugin that is not inherited does not count.
    Stream<Coordinate> uses(boolean own) {
        return project.children()
                      .stream()
                      .filter(node -> !node.name()
                                           .equals("parent"))
                      .flatMap(node -> named(node, own));
    }

    private static Stream<Coordinate> named(XmlNode node, boolean own) {
        if (UNUSED.contains(node.name()) || !own && node.name().equals("plugin") && node.textOf("inherited")
                                                                                        .equals("false")) {
            return Stream.empty();
        }

        var deeper = node.children().stream().flatMap(child -> named(child, own));

        if (node.children().isEmpty()) {
            return written(node.text());
        }

        return node.textOf("groupId")
                   .isEmpty() || node.textOf("artifactId")
                                     .isEmpty()
               ? deeper
               : Stream.concat(Stream.of(named(node)), deeper);
    }

    /// A coordinate written as text, `groupId:artifactId:version` and on.
    private static Stream<Coordinate> written(String text) {
        return WRITTEN.matcher(text)
                      .results()
                      .filter(found -> found.group()
                                            .equals(text))
                      .map(found -> Coordinate.coordinate(found.group(1),
                                                          found.group(2)));
    }

    Stream<Coordinate> imports() {
        return scopes().flatMap(scope -> scope.path("dependencyManagement", "dependencies", "dependency"))
                     .filter(node -> node.textOf("scope")
                                         .equals("import"))
                     .map(Pom::named);
    }

    List<Plugin> plugins() {
        return scopes().flatMap(scope -> scope.path("build", "plugins", "plugin"))
                     .map(Plugin::plugin)
                     .toList();
    }

    List<Plugin> managedPlugins() {
        return scopes().flatMap(scope -> scope.path("build", "pluginManagement", "plugins", "plugin"))
                     .map(Plugin::plugin)
                     .toList();
    }

    private static Coordinate named(XmlNode node) {
        return Coordinate.coordinate(node.textOf("groupId"), node.textOf("artifactId"));
    }

    /// A plugin declaration: its own coordinate, whether children inherit it, and every coordinate it brings in (itself and whatever
    /// its dependencies, configuration and executions name).
    record Plugin(Coordinate coordinate, boolean inherited, List<Coordinate> uses) {
        static Plugin plugin(XmlNode node) {
            var group = node.textOf("groupId");
            var own = Coordinate.coordinate(group.isEmpty()
                                            ? "org.apache.maven.plugins"
                                            : group,
                                            node.textOf("artifactId"));
            var brought = node.children().stream().flatMap(child -> named(child, true));

            return new Plugin(own,
                              !node.textOf("inherited").equals("false"),
                              Stream.concat(Stream.of(own), brought).toList());
        }
    }
}
