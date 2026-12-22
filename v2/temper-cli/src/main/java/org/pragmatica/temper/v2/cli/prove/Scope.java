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
/// and why, the paths no module owns, and what became of every changed path. Modules are directories, the root pom's is "".
/// Pure: the poms and the paths are the whole input, and nothing here knows a target repository.
/// Doubt selects more, never less; a pom that cannot be read or a module that is not there is a refusal, never a smaller scope.
/// A module that is in the reactor now and was not at the branch point is changed, whatever became of its files: nothing built it before.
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
                     .map((before, after) -> compute(before,
                                                     after,
                                                     input.changed()));
    }

    private static Scope compute(Reactor before, Reactor after, List<String> paths) {
        var fates = new TreeMap<String, Fate>();

        paths.forEach(path -> fates.put(path, fate(before, after, path)));
        var everything = Option.from(fates.entrySet()
                                          .stream()
                                          .filter(entry -> entry.getValue() instanceof Fate.Everything)
                                          .map(entry -> entry.getKey() + " changed")
                                          .findFirst());
        var changed = everything.isPresent()
                      ? new TreeSet<>(after.modules().keySet())
                      : Stream.concat(fates.values().stream().flatMap(Scope::selected),
                                      added(before, after))
                              .collect(Collectors.toCollection(TreeSet::new));
        var others = fates.entrySet()
                          .stream()
                          .filter(entry -> entry.getValue() instanceof Fate.Other)
                          .map(Map.Entry::getKey)
                          .toList();

        return scope(List.copyOf(changed),
                     dependents(before, after, paths, changed),
                     everything,
                     others,
                     fates,
                     new TreeMap<>(),
                     List.of());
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
    private static List<String> dependents(Reactor before, Reactor after, List<String> paths, Set<String> changed) {
        var removed = before.modules()
                            .entrySet()
                            .stream()
                            .filter(entry -> !after.modules()
                                                   .containsKey(entry.getKey()))
                            .map(entry -> entry.getValue()
                                               .coordinate());
        var now = changed.stream()
                         .flatMap(directory -> Stream.of(Option.option(after.modules().get(directory)),
                                                         Option.option(before.modules().get(directory))))
                         .flatMap(Option::stream)
                         .map(Pom::coordinate);
        var poms = paths.stream()
                        .flatMap(path -> Stream.of(before.at(path),
                                                   after.at(path)))
                        .flatMap(Option::stream)
                        .filter(pom -> !before.at(pom.file())
                                              .map(Pom::project)
                                              .map(XmlNode::shape)
                                              .equals(after.at(pom.file()).map(Pom::project).map(XmlNode::shape)))
                        .map(Pom::coordinate);
        var targets = Stream.of(removed, now, poms).flatMap(stream -> stream).collect(Collectors.toSet());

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
