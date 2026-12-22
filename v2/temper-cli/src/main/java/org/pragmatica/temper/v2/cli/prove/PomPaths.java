package org.pragmatica.temper.v2.cli.prove;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// What the paths written in a module's poms, its own and inherited, reach outside its directory. Any element text or attribute may be a
/// path, `<parent>` and the `<modules>` lists apart; each resolves against the module's own directory, as Maven does for an inherited one.
/// `targets` are the files and directories of the repository reached, `unresolved` the values that may reach anywhere because a property
/// in them is unknown, `outside` the values holding a property that point out of the repository.
record PomPaths(List<String> targets, List<String> unresolved, List<String> outside) {
    /// Stands for the repository root in a resolved property, to tell it from an absolute path of the machine.
    private static final String ROOT = "\u0001";
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^{}$]*)}");
    private static final Pattern WEB_ADDRESS = Pattern.compile("(?i)https?://\\S*");
    private static final Pattern SEPARATORS = Pattern.compile("[\\s,;=|\"']+|:(?![^{}]*})");
    private static final Pattern PATH_NAME = Pattern.compile("(?i)source|filter|.*(directory|dir|file|folder)");
    private static final int ROUNDS = 32;
    private static final int CANDIDATES = 32;
    private static final int LONGEST = 2048;

    static PomPaths pomPaths(List<String> targets, List<String> unresolved, List<String> outside) {
        return new PomPaths(List.copyOf(targets), List.copyOf(unresolved), List.copyOf(outside));
    }

    /// `chain` is the module and its parents inside the repository, nearest first.
    static PomPaths pomPaths(List<Pom> chain) {
        var found = new Found(chain.getFirst().directory(),
                              properties(chain),
                              new LinkedHashSet<>(),
                              new LinkedHashSet<>(),
                              new LinkedHashSet<>());

        chain.stream().flatMap(pom -> values(pom.project())).forEach(found::take);

        return pomPaths(List.copyOf(found.targets), List.copyOf(found.unresolved), List.copyOf(found.outside));
    }

    boolean holds(String path) {
        return targets.stream()
                      .anyMatch(target -> within(path, target));
    }

    private static boolean within(String path, String directory) {
        return directory.isEmpty() || path.equals(directory) || path.startsWith(directory + "/");
    }

    /// The text of one element or attribute, under its name.
    private record Value(String name, String text) {
        static Value value(String name, String text) {
            return new Value(name, text);
        }
    }

    /// Without a property or a `..` a text stays in the module's directory or is a path of the machine.
    private static boolean mayLeave(Value value) {
        return value.text()
                    .contains("${") || value.text()
                                            .contains("..");
    }

    private static Stream<Value> values(XmlNode project) {
        return project.children()
                      .stream()
                      .filter(node -> !node.name()
                                           .equals("parent"))
                      .flatMap(PomPaths::valuesUnder);
    }

    private static Stream<Value> valuesUnder(XmlNode node) {
        if (node.name().equals("modules")) {
            return Stream.empty();
        }

        var own = Stream.concat(Stream.of(Value.value(node.name(), node.text())),
                                node.attributes()
                                    .entrySet()
                                    .stream()
                                    .map(attribute -> Value.value(attribute.getKey(),
                                                                  attribute.getValue())));

        return Stream.concat(own.filter(PomPaths::mayLeave),
                             node.children().stream().flatMap(PomPaths::valuesUnder));
    }

    /// Every value a property may have: the nearest pom's own, plus whatever any profile gives it, and the built-ins of the module.
    private static Map<String, List<String>> properties(List<Pom> chain) {
        var found = new HashMap<String, List<String>>();

        chain.reversed()
             .forEach(pom -> pom.project()
                                .path("properties")
                                .flatMap(node -> node.children()
                                                     .stream())
                                .forEach(node -> found.put(node.name(),
                                                           List.of(node.text()))));
        chain.forEach(pom -> pom.project()
                                .path("profiles", "profile", "properties")
                                .flatMap(node -> node.children()
                                                     .stream())
                                .forEach(node -> found.merge(node.name(),
                                                             List.of(node.text()),
                                                             PomPaths::union)));
        builtIns(chain).forEach((name, value) -> found.put(name, List.of(value)));

        return found;
    }

    private static List<String> union(List<String> left, List<String> right) {
        return Stream.concat(left.stream(),
                             right.stream())
                     .distinct()
                     .toList();
    }

    private static Map<String, String> builtIns(List<Pom> chain) {
        var module = chain.getFirst();
        var base = ROOT + "/" + module.directory();
        var found = new HashMap<String, String>();

        List.of("basedir", "project.basedir", "pom.basedir").forEach(name -> found.put(name, base));
        List.of("maven.multiModuleProjectDirectory",
                "session.executionRootDirectory",
                "session.rootDirectory",
                "project.rootDirectory",
                "user.dir").forEach(name -> found.put(name, ROOT));
        IntStream.range(1,
                        chain.size())
                 .forEach(i -> found.put("project." + "parent.".repeat(i) + "basedir",
                                         ROOT + "/" + chain.get(i).directory()));
        List.of("project.version", "project.name", "project.build.finalName", "project.packaging").forEach(name -> found.put(name,
                                                                                                                             "v"));
        found.put("project.groupId",
                  module.coordinate().group());
        found.put("project.artifactId",
                  module.coordinate().artifact());
        found.put("project.build.directory", base + "/target");
        found.put("project.build.outputDirectory", base + "/target/classes");
        found.put("project.build.testOutputDirectory", base + "/target/test-classes");
        found.put("project.build.sourceDirectory", base + "/src/main/java");
        found.put("project.build.testSourceDirectory", base + "/src/test/java");

        return found;
    }

    private record Found(String directory,
                         Map<String, List<String>> properties,
                         LinkedHashSet<String> targets,
                         LinkedHashSet<String> unresolved,
                         LinkedHashSet<String> outside) {
        private Value take(Value value) {
            var raw = WEB_ADDRESS.matcher(value.text()).replaceAll("");

            expand(raw).stream()
                  .flatMap(text -> Arrays.stream(SEPARATORS.split(text)))
                  .forEach(token -> classify(value,
                                             trimmed(token.replace('\\', '/'))));

            return value;
        }

        /// Every reading of the text; a text with too many of them is left as written, so that it counts as unresolved.
        private List<String> expand(String raw) {
            var found = List.of(raw);

            for (var round = 0; round < ROUNDS; round++) {
                var next = found.stream().flatMap(this::step).distinct().toList();

                if (next.size() > CANDIDATES) {
                    return List.of(raw);
                }

                if (next.equals(found)) {
                    break;
                }

                found = next;
            }

            return found;
        }

        private Stream<String> step(String text) {
            return Option.from(PROPERTY.matcher(text)
                                       .results()
                                       .filter(match -> properties.containsKey(match.group(1)))
                                       .findFirst())
                         .map(match -> replaced(text, match))
                         .or(Stream.of(text));
        }

        private Stream<String> replaced(String text, MatchResult match) {
            return properties.get(match.group(1))
                             .stream()
                             .map(replacement -> bounded(text,
                                                         text.replace(match.group(),
                                                                      replacement)));
        }

        private static String bounded(String text, String replaced) {
            return replaced.length() > LONGEST
                   ? text
                   : replaced;
        }

        /// An option such as `-I../include` and a `file://` address keep only their path.
        private static String trimmed(String token) {
            var option = token.startsWith("-")
                         ? Stream.of("..", "${", ROOT).mapToInt(token::indexOf).filter(at -> at > 0).min()
                         : OptionalInt.empty();
            var path = token.substring(option.orElse(0));

            return path.startsWith("//") && (path.startsWith("${", 2) || path.startsWith(ROOT, 2))
                   ? path.substring(2)
                   : path;
        }

        private Value classify(Value value, String token) {
            var segments = Arrays.asList(token.split("/", -1));

            if (token.contains("${")) {
                return classifyUnknown(value, token, segments);
            }

            var absolute = token.startsWith("/");

            if (!absolute && !token.startsWith(ROOT) && !segments.contains("..")) {
                return value;
            }

            var reached = absolute
                          ? Option.<String> none()
                          : resolve(literal(segments));

            if (reached.isEmpty() && value.text().contains("${")) {
                outside.add(value.text());
            }

            reached.filter(target -> !within(target, directory)).onPresent(targets::add);

            return value;
        }

        private Value classifyUnknown(Value value, String token, List<String> segments) {
            var external = PROPERTY.matcher(token).results().map(match -> match.group(1)).anyMatch(Found::external);

            if (external || token.startsWith("/")) {
                outside.add(value.text());

                return value;
            }

            var pathLike = token.contains("/") || token.startsWith("${") && token.endsWith("}") && PATH_NAME.matcher(value.name()).matches();
            var first = IntStream.range(0,
                                        segments.size())
                                 .filter(i -> segments.get(i)
                                                      .contains("${"))
                                 .findFirst()
                                 .orElse(0);
            var leaves = first == 0
                         ? segments.getFirst().startsWith("${")
                         : !resolve(segments.subList(0, first)).map(prefix -> within(prefix, directory)).or(false);

            if (pathLike && (leaves || segments.subList(first, segments.size()).contains(".."))) {
                unresolved.add(value.text());
            }

            return value;
        }

        private static boolean external(String property) {
            return property.contains(":") || Stream.of("env.", "settings.", "user.", "java.").anyMatch(property::startsWith);
        }

        /// The leading segments that are no pattern.
        private static List<String> literal(List<String> segments) {
            return segments.stream()
                           .takeWhile(segment -> !segment.contains("*") && !segment.contains("?"))
                           .toList();
        }

        private Option<String> resolve(List<String> segments) {
            var path = segments.stream().collect(Collectors.joining("/"));

            return path.startsWith(ROOT)
                   ? RepoPaths.resolve("",
                                       path.substring(ROOT.length()))
                   : RepoPaths.resolve(directory, path);
        }
    }
}
