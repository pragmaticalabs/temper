package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The plan of `temper prove`.
public record Plan(List<Job> jobs,
                   SortedMap<String, String> leftToCi,
                   SortedMap<String, SortedMap<String, String>> classesLeftToCi,
                   List<String> noTestClasses,
                   List<String> uncovered,
                   List<String> unusedEntries) {
    private static Plan plan(List<Job> jobs,
                             SortedMap<String, String> leftToCi,
                             SortedMap<String, SortedMap<String, String>> classesLeftToCi,
                             List<String> noTestClasses,
                             List<String> uncovered,
                             List<String> unusedEntries) {
        return new Plan(jobs, leftToCi, classesLeftToCi, noTestClasses, uncovered, unusedEntries);
    }

    public static Result<Plan> plan(PlanInput input, XmlReader reader) {
        return Result.success(plan(List.of(), new TreeMap<>(), new TreeMap<>(), List.of(), List.of(), List.of()));
    }

    /// Why nothing runs, when no job is selected.
    public Option<String> nothingSelected() {
        return Option.none();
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
