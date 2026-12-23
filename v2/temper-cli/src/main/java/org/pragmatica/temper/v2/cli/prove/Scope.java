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
/// and why, the paths no module owns, what became of every changed path, where doubt selected more and why, and the modules that may
/// read any file. Modules are directories, the root pom's is "".
/// Pure: the poms and the paths are the whole input, and nothing here knows a target repository.
/// Doubt selects more, never less; a pom that cannot be read or a module that is not there is a refusal, never a smaller scope.
/// A module that is in the reactor now and was not at the branch point is changed, whatever became of its files: nothing built it before.
/// A file belongs to the nearest module above it and to every module whose pom names a path that holds it (`PomPaths`).
/// A document is a path that a `DocumentRule` matches: it does not change the module it lies in. A pom and a path with a `src`
/// directory in it or under `.temper/` or `.mvn/` are never documents.
///
/// What this cannot see, so that a change selects too little:
/// - a file a test or a build step reaches by a path no pom states, or through a symlink;
/// - a module that names the repository root: it is in `readsAnything` and selected by nothing it reads there;
/// - a path into another module that holds no `..` step where a pom writes it, such as one that starts with an unknown property;
/// - a path inside a longer value: an option, a list, an address, or a pattern with `*`;
/// - the importers of a changed pom that no module list or parent chain holds; that pom is always in `otherFiles`.
public record Scope(List<String> changed,
                    List<String> dependents,
                    Option<String> everything,
                    List<String> otherFiles,
                    SortedMap<String, Fate> fates,
                    SortedMap<String, List<String>> doubts,
                    List<String> readsAnything) {
    private static Scope scope(List<String> changed,
                               List<String> dependents,
                               Option<String> everything,
                               List<String> otherFiles,
                               SortedMap<String, Fate> fates,
                               SortedMap<String, List<String>> doubts,
                               List<String> readsAnything) {
        return new Scope(changed, dependents, everything, otherFiles, fates, doubts, readsAnything);
    }

    /// The paths a glob matches are documents; `readers` are the modules that read them, none when no module does.
    public record DocumentRule(String glob, List<String> readers) {
        public static DocumentRule documentRule(String glob, List<String> readers) {
            return new DocumentRule(glob, List.copyOf(readers));
        }
    }

    public static Result<Scope> scope(ScopeInput input, XmlReader reader) {
        return scope(input, List.of(), reader);
    }

    /// `documents` are tried in order, the first that matches decides; one whose reader is not in the reactor is passed over.
    public static Result<Scope> scope(ScopeInput input, List<DocumentRule> documents, XmlReader reader) {
        return Result.all(Reactor.load(input.branchPoint(),
                                       reader),
                          Reactor.load(input.head(),
                                       reader))
                     .map((before, after) -> compute(before,
                                                     after,
                                                     documents,
                                                     input.changed()));
    }

    private static Scope compute(Reactor before, Reactor after, List<DocumentRule> documents, List<String> paths) {
        var reach = reach(after);
        var fates = new TreeMap<String, Fate>();

        paths.forEach(path -> fates.put(path, reached(after, reach, path, fate(before, after, documents, path))));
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
                                                                          "unresolved property in the path " + value)));
        }

        var changed = everything.isPresent()
                      ? new TreeSet<>(after.modules().keySet())
                      : Stream.concat(Stream.concat(fates.values().stream().flatMap(Scope::selected),
                                                    doubts.keySet().stream()),
                                      added(before, after))
                              .collect(Collectors.toCollection(TreeSet::new));
        var others = fates.entrySet()
                          .stream()
                          .filter(entry -> entry.getValue() instanceof Fate.Other || outsidePom(before,
                                                                                                after,
                                                                                                entry.getKey()))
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
        var readsAnything = reach.entrySet()
                                 .stream()
                                 .filter(entry -> entry.getValue()
                                                       .anything())
                                 .map(Map.Entry::getKey)
                                 .toList();

        return scope(List.copyOf(changed),
                     dependents(before, after, paths, changed),
                     everything,
                     others,
                     fates,
                     doubts,
                     readsAnything);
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

    /// The fate with the modules added whose poms name the path: from outside their directory, and for a document the module it
    /// lies in too.
    private static Fate reached(Reactor after, SortedMap<String, PomPaths> reach, String path, Fate fate) {
        var own = fate instanceof Fate.Document
                  ? holder(after, path).stream()
                  : Stream.<String> empty();

        return owned(fate,
                     Stream.concat(owners(reach, path).stream(), own).toList());
    }

    /// The module the path lies in, when its own pom names a directory that holds it; one that only aggregates owns its `src/`
    /// and nothing else.
    private static Option<String> holder(Reactor after, String path) {
        var directory = nearest(after, path);

        return Option.option(after.modules().get(directory))
                     .filter(module -> !module.aggregates() && PomPaths.namedInside(module, path))
                     .map(_ -> directory);
    }

    /// The fate with the modules added that reach the path.
    private static Fate owned(Fate fate, List<String> owners) {
        return fate instanceof Fate.Everything || owners.isEmpty()
               ? fate
               : selecting(fate,
                           Stream.concat(selected(fate), owners.stream()).distinct().sorted().toList());
    }

    /// A document that a pom names stays a document.
    private static Fate selecting(Fate fate, List<String> modules) {
        return fate instanceof Fate.Document document
               ? Fate.Document.document(document.readers(), document.unread(), modules)
               : Fate.Selects.selects(modules);
    }

    private static String doubt(SortedMap<String, List<String>> doubts, String subject, String reason) {
        doubts.merge(subject,
                     List.of(reason),
                     (left, right) -> Stream.concat(left.stream(),
                                                    right.stream())
                                            .toList());

        return reason;
    }

    private static boolean outsidePom(Reactor before, Reactor after, String path) {
        return (path.equals("pom.xml") || path.endsWith("/pom.xml"))
               && before.at(path)
                        .isEmpty()
               && after.at(path)
                       .isEmpty();
    }

    private static Stream<String> added(Reactor before, Reactor after) {
        return after.modules()
                    .keySet()
                    .stream()
                    .filter(directory -> !before.modules()
                                                .containsKey(directory));
    }

    private static Stream<String> selected(Fate fate) {
        return switch (fate) {
            case Fate.Selects selects -> selects.modules().stream();
            case Fate.Document document -> document.modules().stream();
            case Fate.Everything _, Fate.Other _, Fate.NoEffect _ -> Stream.empty();
        };
    }

    private static Fate fate(Reactor before, Reactor after, List<DocumentRule> documents, String path) {
        if (path.startsWith(".mvn/")) {
            return Fate.Everything.everything();
        }

        return after.at(path)
                    .map(pom -> pomFate(before, after, pom))
                    .or(() -> before.at(path)
                                    .map(old -> goneFate(before, after, old))
                                    .or(() -> document(after, documents, path).or(() -> fileFate(after, path))));
    }

    /// The first pattern that matches decides, whether or not its readers are there.
    private static Option<Fate> document(Reactor after, List<DocumentRule> documents, String path) {
        return Option.from(documents.stream()
                                    .filter(_ -> mayBeDocument(path))
                                    .filter(rule -> Glob.matches(rule.glob(),
                                                                 path))
                                    .findFirst()
                                    .map(rule -> readBy(after, rule)));
    }

    private static Fate readBy(Reactor after, DocumentRule rule) {
        var present = rule.readers().stream().filter(after.modules()::containsKey).toList();

        return Fate.Document.document(present,
                                      present.isEmpty() && !rule.readers().isEmpty(),
                                      List.of());
    }

    private static boolean mayBeDocument(String path) {
        var rooted = "/" + path;

        return Stream.of("/src/", "/.temper/", "/.mvn/").noneMatch(rooted::contains) && !rooted.endsWith("/pom.xml");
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

    private static String nearest(Reactor after, String path) {
        var directory = RepoPaths.directory(path);

        while (!directory.isEmpty() && !after.modules().containsKey(directory)) {
            directory = RepoPaths.directory(directory);
        }

        return directory;
    }

    /// The nearest module directory above the path; a module that only aggregates owns its `src/` and nothing else.
    private static Fate fileFate(Reactor after, String path) {
        var owner = nearest(after, path);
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
