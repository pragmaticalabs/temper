package org.pragmatica.temper.v2.cli.prove;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;


/// The poms of one commit: the modules (every `<module>` reachable from the root pom, profile modules included, keyed by directory)
/// and the parent poms of theirs that the repository holds outside the module lists.
record Reactor(Map<String, Pom> modules, Map<String, Pom> parents) {
    private static final Set<String> BOUND_PLUGINS = Set.of("maven-clean-plugin",
                                                            "maven-resources-plugin",
                                                            "maven-compiler-plugin",
                                                            "maven-surefire-plugin",
                                                            "maven-failsafe-plugin",
                                                            "maven-jar-plugin",
                                                            "maven-install-plugin",
                                                            "maven-deploy-plugin");

    /// What a packaging binds beyond the plugins above; a packaging not listed here may bind anything.
    private static final Map<String, Set<String>> PACKAGINGS = Map.of("jar",
                                                                      Set.of(),
                                                                      "pom",
                                                                      Set.of(),
                                                                      "war",
                                                                      Set.of("maven-war-plugin"),
                                                                      "ear",
                                                                      Set.of("maven-ear-plugin"),
                                                                      "ejb",
                                                                      Set.of("maven-ejb-plugin"),
                                                                      "rar",
                                                                      Set.of("maven-rar-plugin"),
                                                                      "maven-plugin",
                                                                      Set.of("maven-plugin-plugin"));

    static Reactor reactor(Map<String, Pom> modules, Map<String, Pom> parents) {
        return new Reactor(modules, parents);
    }

    static Result<Reactor> load(Map<String, String> files, XmlReader reader) {
        return modules(files, reader).flatMap(modules -> parents(files, modules, reader).map(parents -> reactor(modules,
                                                                                                                parents)));
    }

    private static Result<Map<String, Pom>> modules(Map<String, String> files, XmlReader reader) {
        var found = new TreeMap<String, Pom>();
        var pending = new ArrayDeque<String>();

        pending.add("pom.xml");
        while (!pending.isEmpty()) {
            var file = pending.poll();
            var known = Option.option(found.get(RepoPaths.directory(file)));

            if (known.map(pom -> pom.file()
                                    .equals(file)).or(false)) {
                continue;
            }

            if (known.isPresent()) {
                return Refusal.usage("two module poms in one directory: " + known.map(Pom::file).or("") + " and " + file).result();
            }

            var read = read(files, file, reader).flatMap(pom -> entries(files, pom).map(entries -> add(found,
                                                                                                       pending,
                                                                                                       pom,
                                                                                                       entries)));

            if (read.isFailure()) {
                return read.map(_ -> found);
            }
        }

        return Result.success(found);
    }

    private static Pom add(Map<String, Pom> found, ArrayDeque<String> pending, Pom pom, Stream<String> entries) {
        found.put(pom.directory(), pom);
        entries.forEach(pending::add);

        return pom;
    }

    private static Result<Pom> read(Map<String, String> files, String file, XmlReader reader) {
        return Option.option(files.get(file))
                     .toResult(Refusal.usage("there is no " + file + " for a module of the reactor"))
                     .flatMap(text -> reader.read(file, text))
                     .map(project -> Pom.pom(file, project));
    }

    /// An entry names a pom file or a directory holding `pom.xml`.
    private static Result<Stream<String>> entries(Map<String, String> files, Pom pom) {
        return Result.allOf(pom.moduleEntries().map(entry -> entry(files, pom, entry)).toList()).map(List::stream);
    }

    private static Result<String> entry(Map<String, String> files, Pom pom, String entry) {
        return RepoPaths.resolve(pom.directory(),
                                 entry)
                        .map(path -> files.containsKey(path)
                                     ? path
                                     : RepoPaths.join(path, "pom.xml"))
                        .toResult(Refusal.usage(pom.file() + ": module " + entry + " leaves the repository"));
    }

    private static Result<Map<String, Pom>> parents(Map<String, String> files,
                                                    Map<String, Pom> modules,
                                                    XmlReader reader) {
        var found = new TreeMap<String, Pom>();
        var pending = new ArrayDeque<Pom>(modules.values());
        var names = modules.values().stream().map(Pom::coordinate).collect(Collectors.toCollection(HashSet::new));

        while (!pending.isEmpty()) {
            var child = pending.poll();
            var candidate = child.parent()
                                 .filter(parent -> !names.contains(parent))
                                 .flatMap(_ -> child.parentPath())
                                 .flatMap(path -> RepoPaths.resolve(child.directory(),
                                                                    path))
                                 .map(path -> files.containsKey(path)
                                              ? path
                                              : RepoPaths.join(path, "pom.xml"))
                                 .filter(files::containsKey);

            if (candidate.isEmpty()) {
                continue;
            }

            var read = read(files, candidate.or(""), reader).map(pom -> adopt(found, pending, names, child, pom));

            if (read.isFailure()) {
                return read.map(_ -> found);
            }
        }

        return Result.success(found);
    }

    /// Maven takes the file at `relativePath` only when its coordinate is the declared parent's.
    private static Pom adopt(Map<String, Pom> found,
                             ArrayDeque<Pom> pending,
                             Set<Coordinate> names,
                             Pom child,
                             Pom pom) {
        if (child.parent().map(pom.coordinate()::equals).or(false)) {
            found.put(pom.file(), pom);
            names.add(pom.coordinate());
            pending.add(pom);
        }

        return pom;
    }

    Stream<Pom> all() {
        return Stream.concat(modules.values().stream(),
                             parents.values().stream());
    }

    Option<Pom> at(String file) {
        return Option.from(all().filter(pom -> pom.file()
                                                  .equals(file)).findFirst());
    }

    /// The pom and its parents inside the repository, nearest first; a parent cycle ends the chain.
    Stream<Pom> lineage(Pom pom) {
        var chain = new LinkedHashMap<String, Pom>();
        var next = Option.some(pom);

        while (next.map(p -> !chain.containsKey(p.file())).or(false)) {
            next.onPresent(p -> chain.put(p.file(), p));
            next = next.flatMap(Pom::parent)
                       .flatMap(parent -> Option.from(all().filter(p -> p.coordinate()
                                                                         .equals(parent)).findFirst()));
        }

        return chain.values()
                    .stream();
    }

    /// The directories of the modules that are `pom` or inherit from it.
    Stream<String> governedBy(Pom pom) {
        return modules.values()
                      .stream()
                      .filter(module -> lineage(module).anyMatch(p -> p.file()
                                                                       .equals(pom.file())))
                      .map(Pom::directory);
    }

    /// Every coordinate the module depends on: its own declarations, what its parents pass down, and what the BOMs it imports import.
    Set<Coordinate> dependenciesOf(Pom module) {
        var chain = lineage(module).toList();
        var parentGroup = module.parent().map(Coordinate::group).or("");
        var used = chain.stream()
                        .flatMap(pom -> pom.plugins()
                                           .stream()
                                           .filter(plugin -> pom == module || plugin.inherited()))
                        .map(Pom.Plugin::coordinate)
                        .collect(Collectors.toSet());
        // Managed additions (dependencies, processor paths) reach a module that uses the plugin, declared or bound by its lifecycle.
        var managed = chain.stream()
                           .flatMap(pom -> pom.managedPlugins()
                                              .stream())
                           .filter(plugin -> used.contains(plugin.coordinate()) || bound(module, plugin));
        var declared = Stream.concat(chain.stream().flatMap(pom -> pom.uses(pom == module)),
                                     managed.flatMap(plugin -> plugin.uses()
                                                                     .stream()));
        var imported = chain.stream()
                            .flatMap(Pom::imports)
                            .map(c -> c.in(module.coordinate(),
                                           parentGroup))
                            .flatMap(c -> boms(c,
                                               new HashSet<>()));

        return Stream.concat(declared.map(c -> c.in(module.coordinate(),
                                                    parentGroup)),
                             imported)
                     .collect(Collectors.toSet());
    }

    /// Whether the module's packaging binds the plugin, so that what is managed for it applies without a declaration.
    private static boolean bound(Pom module, Pom.Plugin plugin) {
        var declared = module.project().textOf("packaging");
        var artifact = plugin.coordinate().artifact();

        return Option.option(PACKAGINGS.get(declared.isEmpty()
                                            ? "jar"
                                            : declared))
                     .map(more -> plugin.uses()
                                        .size() > 1 && (BOUND_PLUGINS.contains(artifact) || more.contains(artifact)))
                     .or(true);
    }

    private Stream<Coordinate> boms(Coordinate imported, Set<String> seen) {
        var deeper = all().filter(pom -> imported.mayName(pom.coordinate()) && seen.add(pom.file()))
                        .toList()
                        .stream()
                        .flatMap(bom -> lineage(bom).flatMap(Pom::imports)
                                               .map(c -> c.in(bom.coordinate(),
                                                              bom.parent().map(Coordinate::group).or("")))
                                               .flatMap(c -> boms(c, seen)));

        return Stream.concat(Stream.of(imported), deeper);
    }
}
