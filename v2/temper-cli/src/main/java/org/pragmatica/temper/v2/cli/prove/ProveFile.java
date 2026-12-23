package org.pragmatica.temper.v2.cli.prove;

import java.util.Set;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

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
                        SortedMap<String, String> skippedTags,
                        Memory memory,
                        SortedMap<String, ModuleRule> modules,
                        List<Rule> otherFiles,
                        List<Rule> readBy,
                        List<Scope.DocumentRule> documents,
                        SortedMap<String, String> timings,
                        List<Rule> readersLeftToCi) {
    public static ProveFile proveFile(List<String> buildFirst,
                                      List<String> arguments,
                                      SortedMap<String, String> skippedTags,
                                      Memory memory,
                                      SortedMap<String, ModuleRule> modules,
                                      List<Rule> otherFiles,
                                      List<Rule> readBy,
                                      List<Scope.DocumentRule> documents,
                                      SortedMap<String, String> timings,
                                      List<Rule> readersLeftToCi) {
        return new ProveFile(List.copyOf(buildFirst),
                             List.copyOf(arguments),
                             Collections.unmodifiableSortedMap(new TreeMap<>(skippedTags)),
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
                         new TreeMap<>(),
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

    /// One entry of `modules`. `shards` comes with a `splitter`; `leftToCi` is why the whole module's tests are left to CI;
    /// `skippedTags` are the module's own, each with the text that says where such tests run.
    /// `seconds` is the measured time of the module's tests.
    public record ModuleRule(Option<Integer> shards,
                             Option<String> splitter,
                             Option<String> goal,
                             Option<List<String>> arguments,
                             Option<Integer> memoryGiB,
                             boolean leaveDependentToCi,
                             boolean ownJob,
                             boolean installsEverything,
                             SortedMap<String, String> skippedTags,
                             Option<String> leftToCi,
                             Option<Integer> seconds) {
        public static ModuleRule moduleRule(Option<Integer> shards,
                                            Option<String> splitter,
                                            Option<String> goal,
                                            Option<List<String>> arguments,
                                            Option<Integer> memoryGiB,
                                            boolean leaveDependentToCi,
                                            boolean ownJob,
                                            boolean installsEverything,
                                            SortedMap<String, String> skippedTags,
                                            Option<String> leftToCi,
                                            Option<Integer> seconds) {
            return new ModuleRule(shards,
                                  splitter,
                                  goal,
                                  arguments.map(List::copyOf),
                                  memoryGiB,
                                  leaveDependentToCi,
                                  ownJob,
                                  installsEverything,
                                  Collections.unmodifiableSortedMap(new TreeMap<>(skippedTags)),
                                  leftToCi,
                                  seconds);
        }
    }

    public record Rule(String glob, String module) {
        public static Rule rule(String glob, String module) {
            return new Rule(glob, module);
        }
    }

    /// Whether a word of a build's command line chooses the modules that are built: a job builds the modules it names and no other.
    public static boolean choosesModules(String word) {
        return Set.of("-am", "--also-make", "-amd", "--also-make-dependents").contains(word) || word.startsWith("-pl") || word.startsWith("--projects") || word.startsWith("--file") || word.startsWith("-f") && !Set.of("-fae",
                                                                                                                                                                                                                         "-ff",
                                                                                                                                                                                                                         "-fn").contains(word);
    }
}
