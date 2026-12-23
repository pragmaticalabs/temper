package org.pragmatica.temper.v2.cli.prove;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.List;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;


/// The poms of one commit: the modules (every `<module>` reachable from the root pom, profile modules included, keyed by directory)
/// and the parent poms of theirs that the repository holds outside the module lists; `config` are the words Maven adds to every command line.
record Reactor(Map<String, Pom> modules, Map<String, Pom> parents, List<String> config) {
    static Reactor reactor(Map<String, Pom> modules, Map<String, Pom> parents, List<String> config) {
        return new Reactor(modules, parents, List.copyOf(config));
    }

    static final String MAVEN_CONFIG = ".mvn/maven.config";

    /// The words Maven adds to every command line run in the repository.
    static List<String> configWords(Map<String, String> files) {
        return Stream.of(files.getOrDefault(MAVEN_CONFIG, "").split("\\s+"))
                     .filter(word -> !word.isEmpty())
                     .toList();
    }

    static Result<Reactor> load(Map<String, String> files, XmlReader reader) {
        return modules(files, reader).flatMap(modules -> parents(files, modules, reader).map(parents -> reactor(modules,
                                                                                                                parents,
                                                                                                                configWords(files))));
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
        // Whether a module uses a managed plugin depends on its packaging too: what is managed counts as used.
        var managed = chain.stream().flatMap(pom -> pom.managedPlugins()
                                                       .stream());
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

    /// The modules `roots` and everything of the reactor they depend on, directly or not.
    Set<String> closure(Collection<String> roots) {
        var found = new TreeSet<>(roots);
        var pending = new ArrayDeque<>(found);

        while (!pending.isEmpty()) {
            Option.option(modules.get(pending.poll()))
                  .map(this::dependenciesOf)
                  .map(declared -> dependencies(declared).filter(found::add)
                                               .toList())
                  .onPresent(pending::addAll);
        }

        return found;
    }

    private Stream<String> dependencies(Set<Coordinate> declared) {
        return modules.values()
                      .stream()
                      .filter(module -> declared.stream()
                                                .anyMatch(name -> name.mayName(module.coordinate())))
                      .map(Pom::directory);
    }

    /// The profiles that have to be active for the reactor to hold a module (directory -> profile ids, none for a module of the
    /// default build). A module listed both ways needs none.
    Map<String, List<String>> profiles() {
        var found = new TreeMap<String, List<String>>();
        var plain = new ArrayDeque<Listed>();
        var profiled = new ArrayDeque<Listed>();

        plain.add(Listed.listed("", List.of()));
        while (!plain.isEmpty() || !profiled.isEmpty()) {
            var next = plain.isEmpty()
                       ? profiled.poll()
                       : plain.poll();
            var pom = Option.option(modules.get(next.directory())).filter(_ -> !found.containsKey(next.directory()));

            pom.onPresent(_ -> found.put(next.directory(), next.profiles()));
            pom.onPresent(module -> listed(module, "modules", next.profiles()).forEach(plain::add));
            pom.onPresent(module -> module.project()
                                          .path("profiles", "profile")
                                          .forEach(profile -> listed(module,
                                                                     profile,
                                                                     with(next.profiles(),
                                                                          profile.textOf("id"))).forEach(profiled::add)));
        }

        return found;
    }

    private Stream<Listed> listed(Pom module, String element, List<String> profiles) {
        return module.project()
                     .children(element)
                     .flatMap(list -> list.children("module"))
                     .flatMap(entry -> directoryOf(module,
                                                   entry.text()).stream())
                     .map(directory -> Listed.listed(directory, profiles));
    }

    private Stream<Listed> listed(Pom module, XmlNode profile, List<String> profiles) {
        return profile.path("modules", "module")
                      .flatMap(entry -> directoryOf(module,
                                                    entry.text()).stream())
                      .map(directory -> Listed.listed(directory, profiles));
    }

    private Option<String> directoryOf(Pom module, String entry) {
        return RepoPaths.resolve(module.directory(),
                                 entry)
                        .map(path -> modules.containsKey(path)
                                     ? path
                                     : RepoPaths.directory(path));
    }

    private static List<String> with(List<String> profiles, String added) {
        return Stream.concat(profiles.stream(),
                             Stream.of(added))
                     .toList();
    }

    private record Listed(String directory, List<String> profiles) {
        static Listed listed(String directory, List<String> profiles) {
            return new Listed(directory, profiles);
        }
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
