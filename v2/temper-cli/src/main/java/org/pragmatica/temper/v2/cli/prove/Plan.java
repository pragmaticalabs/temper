package org.pragmatica.temper.v2.cli.prove;

import java.util.TreeSet;
import java.util.TreeMap;
import java.util.SortedSet;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The plan of `temper prove`: the ordered jobs, and everything that is not in one of them. Modules are directories, the root is "".
/// Every selected module is in a job (with all its shards), in `leftToCi` with its reason, or in `noTestClasses`; one that
/// `prove.json` leaves to CI is in `leftToCi` and in a job that only compiles it. `uncovered` are
/// the changed paths that no module owns and no rule covers, `unusedEntries` what `prove.json` names and the reactor or the module
/// does not have. `builds` are all the modules any job builds. `notRun` are, per tested or built module, the test-named
/// sources its job does not run and why; `gone` the classes counted at the branch point whose source is no longer there. `scannersLeftToCi` are the modules that `prove.json` says read sources outside
/// themselves, which the change reaches and no job tests.
public record Plan(List<Job> jobs,
                   SortedMap<String, String> leftToCi,
                   List<String> noTestClasses,
                   List<String> uncovered,
                   List<String> unusedEntries,
                   List<String> builds,
                   List<String> scannersLeftToCi,
                   SortedMap<String, List<String>> notRun,
                   SortedMap<String, List<String>> gone,
                   SortedMap<String, List<String>> unread,
                   List<Required> required) {
    static Plan plan(List<Job> jobs,
                     SortedMap<String, String> leftToCi,
                     List<String> noTestClasses,
                     List<String> uncovered,
                     List<String> unusedEntries,
                     List<String> builds,
                     List<String> scannersLeftToCi,
                     SortedMap<String, List<String>> notRun,
                     SortedMap<String, List<String>> gone,
                     SortedMap<String, List<String>> unread,
                     List<Required> required) {
        return new Plan(jobs,
                        leftToCi,
                        noTestClasses,
                        uncovered,
                        unusedEntries,
                        builds,
                        scannersLeftToCi,
                        notRun,
                        gone,
                        unread,
                        required);
    }

    public static Result<Plan> plan(PlanInput input, XmlReader reader) {
        return Reactor.load(input.head(),
                            reader)
                      .flatMap(reactor -> Selection.selection(input, reactor).planned(input, reactor));
    }

    /// The modules whose class lists the splitter has to give before `plan` can be called.
    public static Result<List<String>> sharded(PlanInput input, XmlReader reader) {
        return Reactor.load(input.head(),
                            reader)
                      .map(reactor -> Selection.selection(input, reactor).sharded(input));
    }

    /// Why no test runs, when no selected module that is built has one; there may still be jobs that only build.
    public Option<String> nothingSelected() {
        return jobs.stream()
                   .flatMap(job -> job.modules()
                                      .stream())
                   .allMatch(module -> noTestClasses.contains(module) || leftToCi.containsKey(module))
               ? Option.some("no test is selected")
               : Option.none();
    }

    /// A job with what the verdict compares: the full names of the classes counted in it, by module (a shard: its own), and its
    /// modules with a "not understood" line. `namesakes` are the counted names that stand in more than one module of the
    /// repository, selected or not, each with all of those modules. Never printed.
    public record Required(Job job,
                           SortedMap<String, List<String>> counted,
                           SortedSet<String> unread,
                           SortedMap<String, SortedSet<String>> namesakes) {
        public static Required required(Job job, SortedMap<String, List<String>> counted, SortedSet<String> unread) {
            return required(job, counted, unread, Collections.emptySortedMap());
        }

        public static Required required(Job job,
                                        SortedMap<String, List<String>> counted,
                                        SortedSet<String> unread,
                                        SortedMap<String, SortedSet<String>> namesakes) {
            return new Required(job,
                                Collections.unmodifiableSortedMap(new TreeMap<>(counted)),
                                Collections.unmodifiableSortedSet(new TreeSet<>(unread)),
                                Collections.unmodifiableSortedMap(new TreeMap<>(namesakes)));
        }
    }

    /// One build. `arguments` is all of `temper build` after `--lane`; memory and time limit are not part of what identifies it.
    public record Job(List<String> modules,
                      Option<Integer> shard,
                      int memoryGiB,
                      int limitMinutes,
                      List<String> arguments) {
        public static Job job(List<String> modules,
                              Option<Integer> shard,
                              int memoryGiB,
                              int limitMinutes,
                              List<String> arguments) {
            return new Job(List.copyOf(modules), shard, memoryGiB, limitMinutes, List.copyOf(arguments));
        }
    }
}
