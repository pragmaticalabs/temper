package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The scope of a change (temper#553): the changed modules, the modules that directly depend on one, whether everything is selected
/// and why, the paths no module owns, what became of every changed path, where doubt selected more and why, and the paths of poms that
/// leave the repository. Modules are directories, the root pom's is "".
/// Pure: the poms and the paths are the whole input, and nothing here knows a target repository.
/// Doubt selects more, never less; a pom that cannot be read or a module that is not there is a refusal, never a smaller scope.
/// A module that is in the reactor now and was not at the branch point is changed, whatever became of its files: nothing built it before.
/// A file belongs to the nearest module above it and to every module whose pom names a path that holds it.
///
/// Only the poms are read, so this cannot see: a file that a test or a build step reaches by a path no pom states (a test reading
/// another module's resources, a path in a descriptor file), a symlink into another module, or a BOM that reaches a changed BOM outside
/// the module lists only through a third one outside them.
public record Scope(List<String> changed,
                    List<String> dependents,
                    Option<String> everything,
                    List<String> otherFiles,
                    SortedMap<String, Fate> fates,
                    SortedMap<String, List<String>> doubts,
                    List<String> outside) {
    private static Scope scope(List<String> changed,
                               List<String> dependents,
                               Option<String> everything,
                               List<String> otherFiles,
                               SortedMap<String, Fate> fates,
                               SortedMap<String, List<String>> doubts,
                               List<String> outside) {
        return new Scope(changed, dependents, everything, otherFiles, fates, doubts, outside);
    }

    public static Result<Scope> scope(ScopeInput input, XmlReader reader) {
        return Result.all(Reactor.load(input.branchPoint(),
                                       reader),
                          Reactor.load(input.head(),
                                       reader))
                     .map((before, after) -> compute(before, after, input, reader));
    }

    private static Scope compute(Reactor before, Reactor after, ScopeInput input, XmlReader reader) {
        var paths = input.changed();
        var reach = reach(after);
        var fates = new TreeMap<String, Fate>();

        paths.forEach(path -> fates.put(path, owned(fate(before, after, path), owners(reach, path))));
        var everything = Option.from(fates.entrySet()
                                          .stream()
                                          .filter(entry -> entry.getValue() instanceof Fate.Everything)
                                          .map(entry -> entry.getKey() + " changed")
                                          .findFirst());
        var doubts = new TreeMap<String, List<String>>();

        if (fates.values().stream().anyMatch(fate -> !(fate instanceof Fate.NoEffect))) {
            reach.forEach((module, found) -> found.unresolved()
                                                  .forEach(value -> doubt(doubts,
                                                                          module,
                                                                          "may read any file: unresolved property in the path " + value)));
        }

        var changed = everything.isPresent()
                      ? new TreeSet<>(after.modules().keySet())
                      : Stream.concat(Stream.concat(fates.values().stream().flatMap(Scope::selected),
                                                    doubts.keySet().stream()),
                                      added(before, after))
                              .collect(Collectors.toCollection(TreeSet::new));
        var others = fates.entrySet()
                          .stream()
                          .filter(entry -> entry.getValue() instanceof Fate.Other)
                          .map(Map.Entry::getKey)
                          .toList();

        changed.forEach(module -> Option.option(after.modules().get(module))
                                        .map(Pom::ownCoordinate)
                                        .filter(Coordinate::doubtful)
                                        .onPresent(own -> doubt(doubts,
                                                                module,
                                                                "unresolved property in its own coordinate " + own.group()
                                                               + ":" + own.artifact()
                                                               + ": any declaration may name it")));
        var boms = outsideBoms(before, after, input, reader, doubts);
        var outside = reach.entrySet()
                           .stream()
                           .flatMap(entry -> entry.getValue()
                                                  .outside()
                                                  .stream()
                                                  .map(value -> entry.getKey() + ": " + value))
                           .toList();

        return scope(List.copyOf(changed),
                     dependents(before, after, paths, changed, boms),
                     everything,
                     others,
                     fates,
                     doubts,
                     outside);
    }

    private static SortedMap<String, PomPaths> reach(Reactor after) {
        var found = new TreeMap<String, PomPaths>();

        after.modules()
             .forEach((directory, module) -> found.put(directory,
                                                       PomPaths.pomPaths(after.lineage(module).toList())));

        return found;
    }

    private static List<String> owners(SortedMap<String, PomPaths> reach, String path) {
        return reach.entrySet()
                    .stream()
                    .filter(entry -> entry.getValue()
                                          .holds(path))
                    .map(Map.Entry::getKey)
                    .toList();
    }

    /// The fate with the modules added that reach the path from outside their directory.
    private static Fate owned(Fate fate, List<String> owners) {
        return fate instanceof Fate.Everything || owners.isEmpty()
               ? fate
               : Fate.Selects.selects(Stream.concat(selected(fate), owners.stream()).distinct().sorted().toList());
    }

    private static String doubt(SortedMap<String, List<String>> doubts, String subject, String reason) {
        doubts.merge(subject,
                     List.of(reason),
                     (left, right) -> Stream.concat(left.stream(),
                                                    right.stream())
                                            .toList());

        return reason;
    }

    /// The coordinates of changed poms that no module list or parent chain holds: such a BOM is still imported by coordinate.
    private static List<Coordinate> outsideBoms(Reactor before,
                                                Reactor after,
                                                ScopeInput input,
                                                XmlReader reader,
                                                SortedMap<String, List<String>> doubts) {
        return input.changed()
                    .stream()
                    .filter(path -> path.endsWith(".xml")
                                    && before.at(path)
                                             .isEmpty()
                                    && after.at(path)
                                            .isEmpty())
                    .flatMap(path -> outsideBom(input, reader, path, doubts).stream())
                    .toList();
    }

    private static Option<Coordinate> outsideBom(ScopeInput input,
                                                 XmlReader reader,
                                                 String path,
                                                 SortedMap<String, List<String>> doubts) {
        var text = Option.option(input.head().get(path)).orElse(Option.option(input.branchPoint().get(path)));
        var read = text.map(content -> reader.read(path, content));

        if (read.map(Result::isFailure).or(false) && (path.equals("pom.xml") || path.endsWith("/pom.xml"))) {
            doubt(doubts, path, "a pom outside the module lists that cannot be read: its importers are not known");
        }

        return read.flatMap(Result::option)
                   .filter(project -> project.name()
                                             .equals("project") && !project.textOf("artifactId")
                                                                           .isEmpty())
                   .map(project -> Pom.pom(path, project).ownCoordinate())
                   .filter(own -> !named(doubts, path, own).doubtful());
    }

    private static Coordinate named(SortedMap<String, List<String>> doubts, String path, Coordinate own) {
        doubt(doubts,
              path,
              own.doubtful()
              ? "a pom outside the module lists with a property in its coordinate: its importers are not selected"
              : "a pom outside the module lists: whoever imports " + own.group()
               + ":" + own.artifact()
               + " is a dependent");

        return own;
    }

    private static Stream<String> added(Reactor before, Reactor after) {
        return after.modules()
                    .keySet()
                    .stream()
                    .filter(directory -> !before.modules()
                                                .containsKey(directory));
    }

    private static Stream<String> selected(Fate fate) {
        return fate instanceof Fate.Selects selects
               ? selects.modules()
                        .stream()
               : Stream.empty();
    }

    private static Fate fate(Reactor before, Reactor after, String path) {
        if (path.startsWith(".mvn/")) {
            return Fate.Everything.everything();
        }

        return after.at(path)
                    .map(pom -> pomFate(before, after, pom))
                    .or(() -> before.at(path)
                                    .map(old -> goneFate(before, after, old))
                                    .or(() -> fileFate(after, path)));
    }

    /// A pom that was there and is not: whoever inherited from it and is still a module builds differently.
    private static Fate goneFate(Reactor before, Reactor after, Pom old) {
        var orphans = before.governedBy(old).filter(after.modules()::containsKey).sorted().toList();

        return orphans.isEmpty()
               ? fileFate(after, old.file())
               : Fate.Selects.selects(orphans);
    }

    private static Fate pomFate(Reactor before, Reactor after, Pom pom) {
        if (before.at(pom.file()).map(old -> old.project()
                                                .shape()
                                                .equals(pom.project().shape())).or(false)) {
            return Fate.NoEffect.noEffect();
        }

        if (pom.file().equals("pom.xml")) {
            return Fate.Everything.everything();
        }

        return selects(after.governedBy(pom).sorted().toList());
    }

    private static Fate selects(List<String> modules) {
        return modules.isEmpty()
               ? Fate.Other.other()
               : Fate.Selects.selects(modules);
    }

    /// The nearest module directory above the path; a module that only aggregates owns its `src/` and nothing else.
    private static Fate fileFate(Reactor after, String path) {
        var directory = RepoPaths.directory(path);

        while (!directory.isEmpty() && !after.modules().containsKey(directory)) {
            directory = RepoPaths.directory(directory);
        }

        var owner = directory;
        var sources = path.startsWith(RepoPaths.join(owner, "src/"));

        return Option.option(after.modules().get(owner))
                     .filter(module -> sources || !module.aggregates())
                     .map(_ -> selects(List.of(owner)))
                     .or(Fate.Other::other);
    }

    /// The modules that declare a changed artifact under the name it has now or had at the branch point, a removed module included.
    private static List<String> dependents(Reactor before,
                                           Reactor after,
                                           List<String> paths,
                                           Set<String> changed,
                                           List<Coordinate> boms) {
        var removed = before.modules()
                            .entrySet()
                            .stream()
                            .filter(entry -> !after.modules()
                                                   .containsKey(entry.getKey()))
                            .map(entry -> entry.getValue()
                                               .ownCoordinate());
        var now = changed.stream()
                         .flatMap(directory -> Stream.of(Option.option(after.modules().get(directory)),
                                                         Option.option(before.modules().get(directory))))
                         .flatMap(Option::stream)
                         .map(Pom::ownCoordinate);
        var poms = paths.stream()
                        .flatMap(path -> Stream.of(before.at(path),
                                                   after.at(path)))
                        .flatMap(Option::stream)
                        .filter(pom -> !before.at(pom.file())
                                              .map(Pom::project)
                                              .map(XmlNode::shape)
                                              .equals(after.at(pom.file()).map(Pom::project).map(XmlNode::shape)))
                        .map(Pom::ownCoordinate);
        var targets = Stream.of(removed,
                                now,
                                poms,
                                boms.stream())
                            .flatMap(stream -> stream)
                            .collect(Collectors.toSet());

        return after.modules()
                    .values()
                    .stream()
                    .filter(module -> !changed.contains(module.directory()))
                    .filter(module -> after.dependenciesOf(module)
                                           .stream()
                                           .anyMatch(declared -> targets.stream()
                                                                        .anyMatch(declared::mayName)))
                    .map(Pom::directory)
                    .sorted()
                    .toList();
    }
}
