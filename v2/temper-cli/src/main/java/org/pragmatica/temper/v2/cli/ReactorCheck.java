package org.pragmatica.temper.v2.cli;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.stream.Stream;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The `-pl` without `-am` refusal (#372). Every job builds against its own Maven repository, so a module selected with `-pl` whose
/// direct dependency is another module of the same reactor, at the reactor's version, can resolve it only when `-am` builds it in that
/// job; the run would sit in the queue and die in seconds. This reads the root pom of `--src` and `<modules>` recursively and refuses
/// at submit, naming the module, the reactor dependency and the fix. `--allow-pl` is the override for an artifact the host's seed holds
/// (the CLI cannot see the seed). `--tests` exempts nothing.
/// MARKED GUESSES: the poms are read from the working directory, which `Sources.bundle` has proven equal to the committed `HEAD`, and
/// the check runs after that proof; a pom that cannot be read or resolved makes the check say so and the submit proceeds, because a
/// refusal on a guess is worse than a late failure; a dependency on a module that is itself selected by the same `-pl` is not a
/// refusal, because the job's reactor holds both; a dependency with no version anywhere whose GA is a reactor module counts as
/// in-reactor; `dependencyManagement` is read from the root pom only; a selector that matches no module is left to Maven.
public sealed interface ReactorCheck {
    String ALLOW = "--allow-pl";
    Set<String> ALSO_MAKE = Set.of("-am", "--also-make");
    Set<String> PROJECTS = Set.of("-pl", "--projects");
    int ROUNDS = 8;

    /// A module of the reactor: its directory relative to the root (`""` for the root), its coordinates, and its direct dependencies.
    record Module(String dir, String groupId, String artifactId, String version, List<Dep> deps) {
        public static Module module(String dir, String groupId, String artifactId, String version, List<Dep> deps) {
            return new Module(dir, groupId, artifactId, version, deps);
        }

        String ga() {
            return groupId + ":" + artifactId;
        }
    }

    /// A direct dependency, its version resolved against the module that declares it (none when no pom gives one).
    record Dep(String groupId, String artifactId, Option<String> version) {
        public static Dep dep(String groupId, String artifactId, Option<String> version) {
            return new Dep(groupId, artifactId, version);
        }

        String ga() {
            return groupId + ":" + artifactId;
        }
    }

    /// None when the submit may go on; some note when the check could not be made (the submit goes on, the note is printed); a refusal when
    /// the command selects a module that depends on its own reactor with no `-am`.
    static Result<Option<String>> check(String kind,
                                        List<String> command,
                                        boolean allowPl,
                                        String src,
                                        Sources sources) {
        var selectors = selectors(command);

        return allowPl || selectors.isEmpty() || command.stream()
                                                        .anyMatch(ALSO_MAKE::contains)
               ? Result.success(Option.<String> none())
               : load(src, sources).<Result<Option<String>>> fold(cause -> Result.success(Option.some(note(cause))),
                                                                  reactor -> refused(kind, reactor, selectors));
    }

    private static String note(Cause cause) {
        return "temper: the -pl check could not be made (" + cause.message() + "); submitting as asked";
    }

    private static Result<Option<String>> refused(String kind, List<Module> reactor, List<String> selectors) {
        var chosen = reactor.stream()
                            .filter(module -> selectors.stream()
                                                       .anyMatch(selector -> matches(module, selector)))
                            .toList();

        return chosen.stream()
                     .flatMap(module -> module.deps()
                                              .stream()
                                              .filter(dep -> inReactor(dep, module, reactor, chosen))
                                              .map(dep -> message(kind, module, dep)))
                     .findFirst()
                     .<Result<Option<String>>> map(text -> Refusal.usage(text).result())
                     .orElseGet(() -> Result.success(Option.<String> none()));
    }

    private static String message(String kind, Module module, Dep dep) {
        return kind
             + ": -pl selects " + module.ga()
             + " (" + (module.dir()
                             .isEmpty()
                       ? "."
                       : module.dir())
             + "), which depends on " + dep.ga()
             + ", a module of the same reactor at its version " + dep.version()
                                                                     .or(module.version())
             + "; every job builds against its own Maven repository, so that module is not there unless the job builds it: add -am"
             + " (or --allow-pl if that artifact is in the host's seed)";
    }

    private static boolean inReactor(Dep dep, Module module, List<Module> reactor, List<Module> chosen) {
        return reactor.stream()
                      .filter(other -> other.ga()
                                            .equals(dep.ga()) && !chosen.contains(other))
                      .anyMatch(other -> dep.version()
                                            .map(version -> version.equals(other.version()))
                                            .or(true));
    }

    private static boolean matches(Module module, String selector) {
        return selector.startsWith(":")
               ? module.artifactId()
                       .equals(selector.substring(1))
               : selector.contains(":")
                 ? module.ga()
                         .equals(selector)
                 : module.dir()
                         .equals(normalized(selector));
    }

    private static String normalized(String path) {
        var parts = new ArrayList<String>();

        Arrays.stream(path.replace('\\', '/').split("/"))
              .filter(part -> !part.isEmpty() && !part.equals("."))
              .forEach(part -> fold(parts, part));

        return String.join("/", parts);
    }

    private static void fold(List<String> parts, String part) {
        if (part.equals("..") && !parts.isEmpty()) {
            parts.removeLast();
        } else {
            parts.add(part);
        }
    }

    /// The modules `-pl`/`--projects` (also `-pl=` and `--projects=`) names; an exclusion (`!x`) selects nothing, an optional marker (`?x`) is dropped.
    static List<String> selectors(List<String> command) {
        var found = new ArrayList<String>();

        for (var index = 0; index < command.size(); index++) {
            var token = command.get(index);

            if (PROJECTS.contains(token) && index + 1 < command.size()) {
                found.addAll(split(command.get(++index)));
            } else if (token.startsWith("-pl=") || token.startsWith("--projects=")) {
                found.addAll(split(token.substring(token.indexOf('=') + 1)));
            }
        }

        return List.copyOf(found);
    }

    private static List<String> split(String value) {
        return Arrays.stream(value.split(","))
                     .map(String::strip)
                     .map(item -> item.startsWith("?")
                                  ? item.substring(1)
                                  : item)
                     .filter(item -> !item.isEmpty() && !item.startsWith("!"))
                     .toList();
    }

    /// The reactor of `src`: the root pom, then `<modules>` recursively, each read through `sources`.
    private static Result<List<Module>> load(String src, Sources sources) {
        return sources.pom(src, "")
                      .flatMap(root -> reactor(src, sources, root, root, ""));
    }

    private static Result<List<Module>> reactor(String src, Sources sources, Pom root, Pom pom, String dir) {
        return module(root, pom, dir).flatMap(module -> nested(src, sources, root, pom, dir).map(rest -> Stream.concat(Stream.of(module),
                                                                                                                       rest.stream())
                                                                                                               .toList()));
    }

    private static Result<List<Module>> nested(String src, Sources sources, Pom root, Pom pom, String dir) {
        return pom.modules()
                  .stream()
                  .map(name -> normalized(dir.isEmpty()
                                          ? name
                                          : dir + "/" + name))
                  .reduce(Result.success(List.<Module> of()),
                          (found, childDir) -> appended(src, sources, root, found, childDir),
                          (left, _) -> left);
    }

    private static Result<List<Module>> appended(String src,
                                                 Sources sources,
                                                 Pom root,
                                                 Result<List<Module>> found,
                                                 String dir) {
        return found.flatMap(modules -> sources.pom(src, dir)
                                               .flatMap(pom -> reactor(src, sources, root, pom, dir))
                                               .map(more -> Stream.concat(modules.stream(),
                                                                          more.stream())
                                                                  .toList()));
    }

    private static Result<Module> module(Pom root, Pom pom, String dir) {
        var rawVersion = pom.version().orElse(pom.parentVersion()).or("");
        var group = pom.groupId().orElse(pom.parentGroupId()).or("");
        var properties = properties(root, pom, rawVersion, group);

        return resolved(properties, rawVersion, location(dir) + " version").flatMap(version -> dependencies(root,
                                                                                                            pom,
                                                                                                            properties,
                                                                                                            dir).map(deps -> Module.module(dir,
                                                                                                                                           group,
                                                                                                                                           pom.artifactId()
                                                                                                                                              .or(""),
                                                                                                                                           version,
                                                                                                                                           deps)));
    }

    private static Map<String, String> properties(Pom root, Pom pom, String rawVersion, String group) {
        var found = new HashMap<String, String>(root.properties());

        found.putAll(pom.properties());
        found.put("project.version", rawVersion);
        found.put("project.groupId", group);
        pom.parentVersion().onPresent(version -> found.put("project.parent.version", version));

        return found;
    }

    private static Result<List<Dep>> dependencies(Pom root, Pom pom, Map<String, String> properties, String dir) {
        return Result.allOf(pom.dependencies()
                               .stream()
                               .map(dependency -> dep(root, properties, dependency, dir))
                               .toList());
    }

    private static Result<Dep> dep(Pom root, Map<String, String> properties, Pom.Dependency dependency, String dir) {
        var raw = dependency.version()
                            .orElse(Option.option(root.managed()
                                                      .get(dependency.groupId() + ":" + dependency.artifactId())));

        return raw.map(value -> resolved(properties,
                                         value,
                                         location(dir)
                                        + " dependency " + dependency.groupId()
                                        + ":" + dependency.artifactId()).map(Option::some))
                  .or(Result.success(Option.<String> none()))
                  .map(version -> Dep.dep(dependency.groupId(),
                                          dependency.artifactId(),
                                          version));
    }

    private static String location(String dir) {
        return dir.isEmpty()
               ? "the root pom"
               : dir + "/pom.xml";
    }

    private static Result<String> resolved(Map<String, String> properties, String value, String what) {
        var current = value;

        for (var round = 0; round < ROUNDS && current.contains("${"); round++) {
            current = substituted(properties, current);
        }

        return current.contains("${")
               ? Refusal.usage(what + " is not resolvable: " + current).<String> result()
               : Result.success(current);
    }

    private static String substituted(Map<String, String> properties, String value) {
        var result = value;

        for (var entry : properties.entrySet()) {
            result = result.replace("${" + entry.getKey() + "}", entry.getValue());
        }

        return result;
    }

    record unused() implements ReactorCheck {}
}
