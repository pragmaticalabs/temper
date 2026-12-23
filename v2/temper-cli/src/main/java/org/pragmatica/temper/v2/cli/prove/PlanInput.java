package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Collections;
import java.util.Map;
import java.util.SortedMap;


/// What the plan is computed from: the scope, the XML files of the head commit, the repository's file, the test classes of each module
/// (module directory -> classes with a test in them, those of skipped tags left out), the lists the splitter gave for each sharded
/// module, and the known test seconds of a module (by directory) or a class (by name). `testNames` are the counted classes by full name:
/// what a verdict looks for. `standing` are the full names of every class of a module's sources that is named as a test, counted or not.
public record PlanInput(Scope scope,
                        Map<String, String> head,
                        ProveFile file,
                        Map<String, List<String>> testClasses,
                        Map<String, List<List<String>>> shardLists,
                        Map<String, Double> seconds,
                        SortedMap<String, List<String>> notRun,
                        SortedMap<String, List<String>> gone,
                        SortedMap<String, List<String>> unread,
                        Map<String, List<String>> testNames,
                        Map<String, List<String>> standing) {
    /// An input without a report of what is not run.
    public static PlanInput planInput(Scope scope,
                                      Map<String, String> head,
                                      ProveFile file,
                                      Map<String, List<String>> testClasses,
                                      Map<String, List<List<String>>> shardLists,
                                      Map<String, Double> seconds) {
        return new PlanInput(scope,
                             Map.copyOf(head),
                             file,
                             Map.copyOf(testClasses),
                             Map.copyOf(shardLists),
                             Map.copyOf(seconds),
                             Collections.emptySortedMap(),
                             Collections.emptySortedMap(),
                             Collections.emptySortedMap(),
                             Map.copyOf(testClasses),
                             Map.copyOf(testClasses));
    }

    /// The same input with what was read from the test sources.
    public PlanInput read(TestReport report) {
        return new PlanInput(scope,
                             head,
                             file,
                             Map.copyOf(report.classes()),
                             shardLists,
                             seconds,
                             report.notRun(),
                             report.gone(),
                             report.unread(),
                             Map.copyOf(report.names()),
                             Map.copyOf(report.standing()));
    }

    public PlanInput split(Map<String, List<List<String>>> lists) {
        return new PlanInput(scope,
                             head,
                             file,
                             testClasses,
                             Map.copyOf(lists),
                             seconds,
                             notRun,
                             gone,
                             unread,
                             testNames,
                             standing);
    }
}
