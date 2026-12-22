package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.SortedMap;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The plan of `temper prove`: the ordered jobs, and everything that is not in one of them. Modules are directories, the root is "".
/// Every selected module is in a job (with all its shards), in `leftToCi` with its reason, or in `noTestClasses`. `uncovered` are
/// the changed paths that no module owns and no rule covers, `unusedEntries` what `prove.json` names and the reactor or the module
/// does not have.
public record Plan(List<Job> jobs,
                   SortedMap<String, String> leftToCi,
                   SortedMap<String, SortedMap<String, String>> classesLeftToCi,
                   List<String> noTestClasses,
                   List<String> uncovered,
                   List<String> unusedEntries) {
    static Plan plan(List<Job> jobs,
                     SortedMap<String, String> leftToCi,
                     SortedMap<String, SortedMap<String, String>> classesLeftToCi,
                     List<String> noTestClasses,
                     List<String> uncovered,
                     List<String> unusedEntries) {
        return new Plan(jobs, leftToCi, classesLeftToCi, noTestClasses, uncovered, unusedEntries);
    }

    public static Result<Plan> plan(PlanInput input, XmlReader reader) {
        return Reactor.load(input.head(),
                            reader)
                      .flatMap(reactor -> Selection.selection(input, reactor).planned(input, reactor));
    }

    /// Why no test runs, when no selected module that is built has one; there may still be jobs that only build.
    public Option<String> nothingSelected() {
        return jobs.stream()
                   .flatMap(job -> job.modules()
                                      .stream())
                   .allMatch(noTestClasses::contains)
               ? Option.some("no test is selected")
               : Option.none();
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
