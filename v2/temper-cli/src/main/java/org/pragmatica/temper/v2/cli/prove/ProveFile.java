package org.pragmatica.temper.v2.cli.prove;

import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// The checked value of `.temper/prove.json` (temper#553): what a target repository says about proving one of its commits. Every
/// name of the repository comes from here. `ProveFileReader` is the way from text; a repository without the file has `empty()`.
///
/// Rules in `otherFiles` are tried in file order on a path no module owns, the first one naming a module of the reactor wins. Rules
/// in `readBy` add their module for every path they match, owned or not. Neither is ever applied to a pom.
/// A path that a pattern of `documents` matches changes no module: only the readers the first such pattern lists are selected, and
/// `otherFiles` and `readBy` are not asked about it. `readersLeftToCi` selects nothing: its modules are named as left to CI when a
/// changed path matches and no job tests them.
/// `timings` maps a file of the repository to a pattern with the groups `name` and `seconds`, one timing per matching line.
public record ProveFile(List<String> buildFirst,
                        List<String> arguments,
                        List<String> skippedTags,
                        Memory memory,
                        SortedMap<String, ModuleRule> modules,
                        List<Rule> otherFiles,
                        List<Rule> readBy,
                        List<Scope.DocumentRule> documents,
                        SortedMap<String, String> timings,
                        List<Rule> readersLeftToCi) {
    public static ProveFile proveFile(List<String> buildFirst,
                                      List<String> arguments,
                                      List<String> skippedTags,
                                      Memory memory,
                                      SortedMap<String, ModuleRule> modules,
                                      List<Rule> otherFiles,
                                      List<Rule> readBy,
                                      List<Scope.DocumentRule> documents,
                                      SortedMap<String, String> timings,
                                      List<Rule> readersLeftToCi) {
        return new ProveFile(List.copyOf(buildFirst),
                             List.copyOf(arguments),
                             List.copyOf(skippedTags),
                             memory,
                             Collections.unmodifiableSortedMap(new TreeMap<>(modules)),
                             List.copyOf(otherFiles),
                             List.copyOf(readBy),
                             List.copyOf(documents),
                             Collections.unmodifiableSortedMap(new TreeMap<>(timings)),
                             List.copyOf(readersLeftToCi));
    }

    /// No file at the branch point: nothing is left out, and one memory default.
    public static ProveFile empty() {
        return proveFile(List.of(),
                         List.of(),
                         List.of(),
                         Memory.memory(Option.none(), Option.none(), Option.none(), new TreeMap<>()),
                         new TreeMap<>(),
                         List.of(),
                         List.of(),
                         List.of(),
                         new TreeMap<>(),
                         List.of());
    }

    public Option<ModuleRule> rule(String module) {
        return Option.option(modules.get(module));
    }

    /// The tags whose classes do not count as tests of the module: the repository's and the module's own.
    public List<String> skippedTagsOf(String module) {
        return Stream.concat(skippedTags.stream(),
                             rule(module).map(ModuleRule::skippedTags).or(List.of()).stream())
                     .distinct()
                     .toList();
    }

    /// The `memoryGiB` object; `using` is keyed by the module named after `using:`.
    public record Memory(Option<Integer> standard,
                         Option<Integer> severalModules,
                         Option<Integer> manyModules,
                         SortedMap<String, Integer> using) {
        public static Memory memory(Option<Integer> standard,
                                    Option<Integer> severalModules,
                                    Option<Integer> manyModules,
                                    SortedMap<String, Integer> using) {
            return new Memory(standard,
                              severalModules,
                              manyModules,
                              Collections.unmodifiableSortedMap(new TreeMap<>(using)));
        }
    }

    /// One entry of `modules`. `shards` comes with a `splitter`; `leftToCi` is keyed by test class, the value is the reason.
    /// `seconds` is the measured time of the module's tests.
    public record ModuleRule(Option<Integer> shards,
                             Option<String> splitter,
                             Option<String> goal,
                             Option<List<String>> arguments,
                             Option<Integer> memoryGiB,
                             boolean leaveDependentToCi,
                             boolean ownJob,
                             boolean installsEverything,
                             List<String> skippedTags,
                             SortedMap<String, String> leftToCi,
                             Option<Integer> seconds) {
        public static ModuleRule moduleRule(Option<Integer> shards,
                                            Option<String> splitter,
                                            Option<String> goal,
                                            Option<List<String>> arguments,
                                            Option<Integer> memoryGiB,
                                            boolean leaveDependentToCi,
                                            boolean ownJob,
                                            boolean installsEverything,
                                            List<String> skippedTags,
                                            SortedMap<String, String> leftToCi,
                                            Option<Integer> seconds) {
            return new ModuleRule(shards,
                                  splitter,
                                  goal,
                                  arguments.map(List::copyOf),
                                  memoryGiB,
                                  leaveDependentToCi,
                                  ownJob,
                                  installsEverything,
                                  List.copyOf(skippedTags),
                                  Collections.unmodifiableSortedMap(new TreeMap<>(leftToCi)),
                                  seconds);
        }
    }

    public record Rule(String glob, String module) {
        public static Rule rule(String glob, String module) {
            return new Rule(glob, module);
        }
    }
}
