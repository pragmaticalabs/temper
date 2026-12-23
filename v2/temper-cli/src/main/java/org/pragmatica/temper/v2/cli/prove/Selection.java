package org.pragmatica.temper.v2.cli.prove;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;


/// Which modules the change selects, and where each of them ends: built and tested, built with no test to run (`noTestClasses`:
/// it has no test class, or `prove.json` without `ownJob` names every one), or left to CI.
record Selection(SortedSet<String> tested,
                 SortedMap<String, String> leftToCi,
                 List<String> noTestClasses,
                 List<String> uncovered) {
    private static final String DEPENDENT_ONLY = "not changed, only depends on a change; prove.json leaves it to CI";
    private static final String ALL_CLASSES = "prove.json leaves every test class of it to CI";
    private static final int NAMED = 5;

    private static Selection selection(SortedSet<String> tested,
                                       SortedMap<String, String> leftToCi,
                                       List<String> noTestClasses,
                                       List<String> uncovered) {
        return new Selection(tested, leftToCi, noTestClasses, uncovered);
    }

    static Selection selection(PlanInput input, Reactor reactor) {
        var scope = input.scope();
        var file = input.file();
        var present = reactor.modules().keySet();
        var others = scope.otherFiles()
                          .stream()
                          .collect(Collectors.toMap(path -> path,
                                                    path -> targets(path, file, reactor),
                                                    (first, _) -> first,
                                                    TreeMap::new));
        var asked = scope.fates()
                         .entrySet()
                         .stream()
                         .filter(entry -> !(entry.getValue() instanceof Fate.Document))
                         .flatMap(entry -> readers(entry.getKey(),
                                                   file,
                                                   reactor));
        var documentReaders = scope.fates().values().stream().flatMap(Selection::documentReader);
        var targets = Stream.of(others.values().stream().flatMap(Option::stream),
                                asked,
                                documentReaders)
                            .flatMap(modules -> modules)
                            .collect(Collectors.toSet());
        var uncovered = others.entrySet()
                              .stream()
                              .filter(entry -> entry.getValue()
                                                    .isEmpty() && readers(entry.getKey(),
                                                                          file,
                                                                          reactor).findAny()
                                                                         .isEmpty())
                              .map(entry -> entry.getKey());
        var unread = scope.fates()
                          .entrySet()
                          .stream()
                          .filter(entry -> entry.getValue() instanceof Fate.Document document && document.unread())
                          .map(entry -> entry.getKey());
        var unowned = Stream.concat(uncovered, unread).sorted().toList();
        var selected = Stream.of(scope.changed(),
                                 scope.dependents(),
                                 targets)
                             .flatMap(modules -> modules.stream())
                             .filter(present::contains)
                             .collect(Collectors.toCollection(TreeSet::new));
        var noTests = selected.stream().filter(module -> classesOf(input, module).isEmpty()).toList();
        var left = new TreeMap<String, String>();

        selected.forEach(module -> reason(input, module, targets).onPresent(why -> left.put(module, why)));
        var built = selected.stream()
                            .filter(module -> noTests.contains(module) || !ownJob(input, module) && allLeft(input,
                                                                                                            module))
                            .filter(module -> !left.containsKey(module))
                            .toList();
        var tested = selected.stream()
                             .filter(module -> !built.contains(module) && !left.containsKey(module))
                             .collect(Collectors.toCollection(TreeSet::new));

        return selection(tested, left, built, unowned);
    }

    private static Stream<String> documentReader(Fate fate) {
        return fate instanceof Fate.Document document
               ? document.readers()
                         .stream()
               : Stream.empty();
    }

    private static boolean buildFile(String path, Reactor reactor) {
        return path.equals("pom.xml") || path.endsWith("/pom.xml") || reactor.at(path)
                                                                             .isPresent();
    }

    private static Option<String> targets(String path, ProveFile file, Reactor reactor) {
        return Option.from(file.otherFiles()
                               .stream()
                               .filter(_ -> !buildFile(path, reactor))
                               .filter(rule -> reactor.modules()
                                                      .containsKey(rule.module()))
                               .filter(rule -> Glob.matches(rule.glob(),
                                                            path))
                               .map(ProveFile.Rule::module)
                               .findFirst());
    }

    private static Stream<String> readers(String path, ProveFile file, Reactor reactor) {
        return file.readBy()
                   .stream()
                   .filter(_ -> !buildFile(path, reactor))
                   .filter(rule -> reactor.modules()
                                          .containsKey(rule.module()))
                   .filter(rule -> Glob.matches(rule.glob(),
                                                path))
                   .map(ProveFile.Rule::module);
    }

    static List<String> classesOf(PlanInput input, String module) {
        return input.testClasses()
                    .getOrDefault(module,
                                  List.of())
                    .stream()
                    .distinct()
                    .sorted()
                    .toList();
    }

    private static Option<String> reason(PlanInput input, String module, Set<String> targets) {
        var rule = input.file().rule(module);
        var dependentOnly = input.scope().dependents().contains(module) && !targets.contains(module);

        if (dependentOnly && rule.map(ProveFile.ModuleRule::leaveDependentToCi).or(false)) {
            return Option.some(DEPENDENT_ONLY);
        }

        return ownJob(input, module) && allLeft(input, module)
               ? Option.some(ALL_CLASSES)
               : Option.none();
    }

    private static boolean ownJob(PlanInput input, String module) {
        return input.file()
                    .rule(module)
                    .map(ProveFile.ModuleRule::ownJob)
                    .or(false);
    }

    /// `prove.json` names every test class the module has, and it has one.
    private static boolean allLeft(PlanInput input, String module) {
        var classes = classesOf(input, module);

        return ! classes.isEmpty() && input.file()
                                           .rule(module)
                                           .map(rule -> rule.leftToCi()
                                                            .keySet()
                                                            .containsAll(classes))
                                           .or(false);
    }

    /// The tested modules whose class lists the splitter has to give.
    List<String> sharded(PlanInput input) {
        return tested.stream()
                     .filter(module -> input.file()
                                            .rule(module)
                                            .flatMap(ProveFile.ModuleRule::shards)
                                            .isPresent())
                     .toList();
    }

    Result<Plan> planned(PlanInput input, Reactor reactor) {
        return Result.allOf(sharded(input).stream().map(module -> split(input, module)).toList())
                     .mapError(Refusal::together)
                     .map(lists -> assembled(input, reactor, lists));
    }

    private Plan assembled(PlanInput input, Reactor reactor, List<Split> splits) {
        var lists = splits.stream()
                          .collect(Collectors.toMap(Split::module,
                                                    Split::lists,
                                                    (first, _) -> first,
                                                    TreeMap::new));
        var jobs = Jobs.jobs(input, reactor, tested, noTestClasses, lists);

        return Plan.plan(jobs,
                         Collections.unmodifiableSortedMap(leftToCi),
                         classesLeft(input),
                         noTestClasses,
                         uncovered,
                         unused(input, reactor),
                         Jobs.built(input, reactor, jobs),
                         withoutEffect(input),
                         scanners(input, reactor));
    }

    /// The modules `readersLeftToCI` names for a changed path that no job tests; documents are not looked up.
    private List<String> scanners(PlanInput input, Reactor reactor) {
        var paths = input.scope()
                         .fates()
                         .entrySet()
                         .stream()
                         .filter(entry -> !(entry.getValue() instanceof Fate.Document))
                         .map(Map.Entry::getKey)
                         .toList();

        return input.file()
                    .readersLeftToCi()
                    .stream()
                    .filter(rule -> reactor.modules()
                                           .containsKey(rule.module()))
                    .filter(rule -> !tested.contains(rule.module()))
                    .filter(rule -> !leftToCi.containsKey(rule.module()))
                    .filter(rule -> paths.stream()
                                         .anyMatch(path -> Glob.matches(rule.glob(),
                                                                        path)))
                    .map(ProveFile.Rule::module)
                    .distinct()
                    .sorted()
                    .toList();
    }

    private SortedMap<String, SortedMap<String, String>> classesLeft(PlanInput input) {
        var found = new TreeMap<String, SortedMap<String, String>>();

        Stream.concat(tested.stream().filter(module -> ownJob(input, module)),
                      noTestClasses.stream())
              .forEach(module -> input.file()
                                      .rule(module)
                                      .map(rule -> present(rule.leftToCi(),
                                                           classesOf(input, module)))
                                      .filter(left -> !left.isEmpty())
                                      .onPresent(left -> found.put(module, left)));

        return Collections.unmodifiableSortedMap(found);
    }

    /// `leaveToCI` without `ownJob` that does not name every test class: all the module's tests run.
    private SortedMap<String, List<String>> withoutEffect(PlanInput input) {
        var found = new TreeMap<String, List<String>>();

        tested.stream()
              .filter(module -> !ownJob(input, module))
              .forEach(module -> input.file()
                                      .rule(module)
                                      .filter(rule -> !rule.leftToCi()
                                                           .isEmpty())
                                      .onPresent(rule -> found.put(module,
                                                                   classesOf(input, module).stream()
                                                                            .filter(name -> !rule.leftToCi()
                                                                                                 .containsKey(name))
                                                                            .toList())));

        return Collections.unmodifiableSortedMap(found);
    }

    private static SortedMap<String, String> present(SortedMap<String, String> left, List<String> classes) {
        var found = new TreeMap<>(left);

        found.keySet().retainAll(classes);

        return Collections.unmodifiableSortedMap(found);
    }

    private List<String> unused(PlanInput input, Reactor reactor) {
        var file = input.file();
        var present = reactor.modules().keySet();
        var first = file.buildFirst()
                        .stream()
                        .filter(module -> !present.contains(module))
                        .map(module -> "buildFirst: " + module);
        var memory = file.memory()
                         .using()
                         .keySet()
                         .stream()
                         .filter(module -> !present.contains(module))
                         .map(module -> "memoryGiB.using:" + module);
        var modules = file.modules()
                          .keySet()
                          .stream()
                          .filter(module -> !present.contains(module))
                          .map(module -> "modules." + module);
        var documents = file.documents()
                            .stream()
                            .flatMap(rule -> rule.readers()
                                                 .stream()
                                                 .map(reader -> ProveFile.Rule.rule(rule.glob(),
                                                                                    reader)))
                            .toList();
        var rules = Stream.of(unusedRules("otherFiles",
                                          file.otherFiles(),
                                          present),
                              unusedRules("readBy",
                                          file.readBy(),
                                          present),
                              unusedRules("documents", documents, present),
                              unusedRules("readersLeftToCI",
                                          file.readersLeftToCi(),
                                          present))
                          .flatMap(found -> found);
        var classes = Stream.concat(tested.stream(),
                                    noTestClasses.stream())
                            .flatMap(module -> file.rule(module)
                                                   .map(rule -> rule.leftToCi()
                                                                    .keySet()
                                                                    .stream()
                                                                    .filter(name -> !classesOf(input, module).contains(name))
                                                                    .map(name -> "modules." + module
                                                                                + ".leaveToCI." + name))
                                                   .or(Stream.empty()));

        return Stream.of(first, memory, modules, rules, classes)
                     .flatMap(entries -> entries)
                     .toList();
    }

    private static Stream<String> unusedRules(String field, List<ProveFile.Rule> rules, Set<String> present) {
        return rules.stream()
                    .filter(rule -> !present.contains(rule.module()))
                    .map(rule -> field + "." + rule.glob() + ": " + rule.module());
    }

    /// The splitter's lists hold exactly the module's test classes, none twice, none unknown, none empty.
    private static Result<Split> split(PlanInput input, String module) {
        var wanted = input.file().rule(module).flatMap(ProveFile.ModuleRule::shards).or(0);

        return Option.option(input.shardLists().get(module))
                     .toResult(Refusals.shards(module, "there are no shard lists"))
                     .flatMap(lists -> checked(module,
                                               lists,
                                               wanted,
                                               classesOf(input, module)));
    }

    private static Result<Split> checked(String module, List<List<String>> lists, int wanted, List<String> own) {
        if (lists.size() != wanted) {
            return Refusals.shards(module,
                                   lists.size() + " shard lists, " + wanted + " shards")
                           .result();
        }

        for (var index = 0; index < lists.size(); index++) {
            if (lists.get(index).isEmpty()) {
                return Refusals.shards(module, "empty shard " + (index + 1)).result();
            }
        }

        var listed = lists.stream().flatMap(List::stream).sorted().toList();
        var missing = own.stream().filter(name -> !listed.contains(name)).limit(NAMED).toList();
        var unknown = listed.stream().filter(name -> !own.contains(name)).distinct().limit(NAMED).toList();
        var twice = listed.stream()
                          .filter(name -> Collections.frequency(listed, name) > 1)
                          .distinct()
                          .limit(NAMED)
                          .toList();

        if (!listed.equals(own)) {
            return Refusals.shards(module,
                                   "the shard lists are not its test classes: missing " + missing
                                  + ", unknown " + unknown
                                  + ", listed twice " + twice).result();
        }

        return Result.success(Split.split(module,
                                          lists.stream().map(list -> list.stream()
                                                                         .sorted()
                                                                         .toList()).toList()));
    }

    private record Split(String module, List<List<String>> lists) {
        static Split split(String module, List<List<String>> lists) {
            return new Split(module, lists);
        }
    }
}
