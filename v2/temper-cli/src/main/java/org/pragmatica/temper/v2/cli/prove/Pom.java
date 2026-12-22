package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// One pom of the repository: where it is, what it is called, its parent and what it declares.
/// Declarations count from the project and every profile. `dependencyManagement` and `pluginManagement` entries are not dependencies,
/// except an imported BOM and the managed additions to a plugin that is in use.
record Pom(String file, Coordinate coordinate, Option<Coordinate> parent, XmlNode project) {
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

    Stream<Coordinate> dependencies() {
        return scopes().flatMap(scope -> scope.path("dependencies", "dependency"))
                     .map(Pom::named);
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

    /// A plugin declaration: its own coordinate, whether children inherit it, and every coordinate it brings in (itself, its
    /// dependencies, annotation processor paths anywhere in its configuration or executions).
    record Plugin(Coordinate coordinate, boolean inherited, List<Coordinate> uses) {
        static Plugin plugin(XmlNode node) {
            var group = node.textOf("groupId");
            var own = Coordinate.coordinate(group.isEmpty()
                                            ? "org.apache.maven.plugins"
                                            : group,
                                            node.textOf("artifactId"));
            var processors = node.descendants()
                                 .filter(e -> e.name()
                                               .equals("path") || e.name()
                                                                   .equals("annotationProcessorPath"));
            var brought = Stream.concat(node.path("dependencies", "dependency"), processors).map(Pom::named);

            return new Plugin(own,
                              !node.textOf("inherited").equals("false"),
                              Stream.concat(Stream.of(own), brought).toList());
        }
    }
}
