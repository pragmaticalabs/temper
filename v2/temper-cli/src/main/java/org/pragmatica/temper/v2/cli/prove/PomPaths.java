package org.pragmatica.temper.v2.cli.prove;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;


/// The paths a module's poms, its own and inherited, name outside its directory: every element text or attribute that holds a `..` step
/// once the directories below are filled in, `<parent>` and the `<modules>` lists apart. Each resolves against the module's own
/// directory, as Maven does for an inherited one. `targets` are the files and directories reached, `unresolved` the values with
/// another property in them, `anything` whether one of them is the repository root.
record PomPaths(List<String> targets, List<String> unresolved, boolean anything) {
    static PomPaths pomPaths(List<String> targets, List<String> unresolved, boolean anything) {
        return new PomPaths(List.copyOf(targets), List.copyOf(unresolved), anything);
    }

    /// `chain` is the module and its parents inside the repository, nearest first.
    static PomPaths pomPaths(List<Pom> chain) {
        var directory = chain.getFirst().directory();
        var values = chain.stream()
                          .flatMap(pom -> pom.project()
                                             .children()
                                             .stream())
                          .filter(node -> !node.name()
                                               .equals("parent"))
                          .flatMap(PomPaths::texts)
                          .distinct()
                          .map(text -> Value.value(text, chain))
                          .filter(Value::leaves)
                          .toList();
        var reached = values.stream()
                            .filter(value -> !value.unresolved())
                            .flatMap(value -> RepoPaths.resolve(directory,
                                                                value.path())
                                                       .stream())
                            .filter(target -> !within(target, directory))
                            .distinct()
                            .toList();

        return pomPaths(reached.stream().filter(target -> !target.isEmpty()).toList(),
                        values.stream().filter(Value::unresolved).map(Value::text).toList(),
                        reached.contains(""));
    }

    /// Whether the module's own pom names, inside its directory, a directory or file that holds the path; a resource directory is
    /// one. Inherited values do not count: a parent's working directory `${project.basedir}` would name every module's whole tree.
    static boolean namedInside(Pom module, String path) {
        var directory = module.directory();

        return module.project()
                     .children()
                     .stream()
                     .filter(node -> !node.name()
                                          .equals("parent"))
                     .flatMap(PomPaths::texts)
                     .filter(text -> !text.isBlank())
                     .map(text -> Value.value(text,
                                              List.of(module)))
                     .filter(value -> !value.unresolved())
                     .flatMap(value -> RepoPaths.resolve(directory,
                                                         value.path())
                                                .stream())
                     .anyMatch(target -> within(target, directory) && within(path, target));
    }

    boolean holds(String path) {
        return targets.stream()
                      .anyMatch(target -> within(path, target));
    }

    private static boolean within(String path, String directory) {
        return directory.isEmpty() || path.equals(directory) || path.startsWith(directory + "/");
    }

    private static Stream<String> texts(XmlNode node) {
        return node.name()
                   .equals("modules")
               ? Stream.empty()
               : Stream.concat(Stream.concat(Stream.of(node.text()),
                                             node.attributes().values().stream()),
                               node.children().stream().flatMap(PomPaths::texts));
    }

    /// A text as written, and the path it is from the module's directory.
    private record Value(String text, String path) {
        static Value value(String text, List<Pom> chain) {
            var root = "."
                     + "/..".repeat((int) Arrays.stream(chain.getFirst().directory().split("/"))
                                                .filter(step -> !step.isEmpty())
                                                .count());
            var parent = chain.size() > 1
                         ? root + "/" + chain.get(1).directory()
                         : "${project.parent.basedir}";

            return new Value(text,
                             text.replace("${basedir}", ".")
                                 .replace("${project.basedir}", ".")
                                 .replace("${project.parent.basedir}", parent)
                                 .replace("${maven.multiModuleProjectDirectory}", root));
        }

        boolean leaves() {
            return List.of(path.split("/")).contains("..");
        }

        /// A property that is not known, or one after other text, where a path may begin anywhere.
        boolean unresolved() {
            return path.contains("${") || text.lastIndexOf("${") > 0;
        }
    }
}
