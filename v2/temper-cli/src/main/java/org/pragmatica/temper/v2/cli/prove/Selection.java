package org.pragmatica.temper.v2.cli.prove;

import java.util.Collections;
import java.util.List;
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


/// Which modules the change selects, and where each of them ends: built and tested, built without a test class (`noTestClasses`), or left to CI.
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
        var targets = Stream.concat(others.values().stream().flatMap(Option::stream),
                                    scope.fates().keySet().stream().flatMap(path -> readers(path, file, reactor)))
                            .collect(Collectors.toSet());
        var uncovered = others.entrySet()
                              .stream()
                              .filter(entry -> entry.getValue()
                                                    .isEmpty() && readers(entry.getKey(),
                                                                          file,
                                                                          reactor).findAny()
                                                                         .isEmpty())
                              .map(entry -> entry.getKey())
                              .toList();
        var selected = Stream.of(scope.changed(),
                                 scope.dependents(),
                                 targets)
                             .flatMap(modules -> modules.stream())
                             .filter(present::contains)
                             .collect(Collectors.toCollection(TreeSet::new));
        var noTests = selected.stream().filter(module -> classesOf(input, module).isEmpty()).toList();
        var left = new TreeMap<String, String>();

        selected.forEach(module -> reason(input, module, targets).onPresent(why -> left.put(module, why)));
        var tested = selected.stream()
                             .filter(module -> !noTests.contains(module) && !left.containsKey(module))
                             .collect(Collectors.toCollection(TreeSet::new));
        var built = noTests.stream().filter(module -> !left.containsKey(module)).toList();

        return selection(tested, left, built, uncovered);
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

        var classes = classesOf(input, module);

        return rule.map(ProveFile.ModuleRule::leftToCi)
                   .filter(left -> !classes.isEmpty() && left.keySet()
                                                             .containsAll(classes))
                   .map(_ -> ALL_CLASSES);
    }

    Result<Plan> planned(PlanInput input, Reactor reactor) {
        return Result.allOf(tested.stream()
                                  .filter(module -> input.file()
                                                         .rule(module)
                                                         .flatMap(ProveFile.ModuleRule::shards)
                                                         .isPresent())
                                  .map(module -> split(input, module))
                                  .toList())
                     .mapError(Refusal::together)
                     .map(lists -> assembled(input, reactor, lists));
    }

    private Plan assembled(PlanInput input, Reactor reactor, List<Split> splits) {
        var lists = splits.stream()
                          .collect(Collectors.toMap(Split::module,
                                                    Split::lists,
                                                    (first, _) -> first,
                                                    TreeMap::new));

        return Plan.plan(Jobs.jobs(input, reactor, tested, noTestClasses, lists),
                         Collections.unmodifiableSortedMap(leftToCi),
                         classesLeft(input),
                         noTestClasses,
                         uncovered,
                         unused(input, reactor));
    }

    private SortedMap<String, SortedMap<String, String>> classesLeft(PlanInput input) {
        var found = new TreeMap<String, SortedMap<String, String>>();

        tested.forEach(module -> input.file()
                                      .rule(module)
                                      .map(rule -> present(rule.leftToCi(),
                                                           classesOf(input, module)))
                                      .filter(left -> !left.isEmpty())
                                      .onPresent(left -> found.put(module, left)));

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
        var rules = Stream.concat(unusedRules("otherFiles", file.otherFiles(), present),
                                  unusedRules("readBy", file.readBy(), present));
        var classes = tested.stream()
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
