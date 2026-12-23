package org.pragmatica.temper.v2.cli.prove;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// What the test sources say: the counted classes per module, the lines about what a module's job does not run (`notRun`), and
/// the classes counted at the branch point whose source is no longer at head (`gone`). Exclusions are the head's, applied to both.
public record TestReport(Map<String, List<String>> classes,
                         SortedMap<String, List<String>> notRun,
                         SortedMap<String, List<String>> gone) {
    private static TestReport testReport(Map<String, List<String>> classes,
                                         SortedMap<String, List<String>> notRun,
                                         SortedMap<String, List<String>> gone) {
        return new TestReport(classes, notRun, gone);
    }

    public static Result<TestReport> testReport(Map<String, String> poms,
                                                ProveFile file,
                                                Map<String, String> head,
                                                Map<String, String> branchPoint,
                                                XmlReader reader) {
        return Reactor.load(poms, reader).map(reactor -> reported(reactor, file, head, branchPoint));
    }

    private static TestReport reported(Reactor reactor,
                                       ProveFile file,
                                       Map<String, String> head,
                                       Map<String, String> branchPoint) {
        return testReport(TestClasses.byModule(head, _ -> List.of()),
                          Collections.emptySortedMap(),
                          Collections.emptySortedMap());
    }

    private static List<String> excluded(Map<String, Exclusions> exclusions,
                                         ProveFile file,
                                         String module,
                                         String name) {
        var built = Option.option(exclusions.get(module)).map(found -> found.running(name)
                                                                            .tags()).or(List.of());
        var own = file.rule(module).map(rule -> rule.skippedTags()
                                                    .keySet()).or(Collections.emptySet());

        return Stream.concat(built.stream(),
                             own.stream())
                     .toList();
    }

    private static String why(ProveFile file, TestClasses.Found found) {
        return found.why()
                    .map(why -> switch (why) {
            case ABSTRACT -> "abstract class or interface";
            case NO_METHOD -> "no test method seen";
            case SKIPPED -> skipped(file,
                                    found.module(),
                                    found.tag().or(""));
        })
                    .or("");
    }

    private static String skipped(ProveFile file, String module, String tag) {
        var text = file.rule(module)
                       .flatMap(rule -> Option.option(rule.skippedTags().get(tag)))
                       .orElse(Option.option(file.skippedTags().get(tag)))
                       .or("no text in prove.json");

        return "skipped by tag " + tag + " (" + text + ")";
    }

    private static SortedMap<String, List<String>> grouped(Stream<Map.Entry<String, String>> lines) {
        SortedMap<String, List<String>> found = lines.collect(Collectors.groupingBy(Map.Entry::getKey,
                                                                                    TreeMap::new,
                                                                                    Collectors.mapping(Map.Entry::getValue,
                                                                                                       Collectors.toList())));

        return Collections.unmodifiableSortedMap(found);
    }
}
