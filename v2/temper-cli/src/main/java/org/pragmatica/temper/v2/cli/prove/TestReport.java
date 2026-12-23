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
    public SortedMap<String, List<String>> unread() {
        return Collections.emptySortedMap();
    }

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
        var exclusions = reactor.modules()
                                .keySet()
                                .stream()
                                .collect(Collectors.toMap(module -> module,
                                                          module -> Exclusions.exclusions(reactor, module)));
        var now = TestClasses.read(head, (module, name) -> excluded(exclusions, file, module, name));
        var before = TestClasses.read(branchPoint,
                                      (module, name) -> excluded(exclusions, file, module, name))
                                .stream()
                                .filter(TestClasses.Found::counted)
                                .collect(Collectors.toMap(TestClasses.Found::path, found -> found));
        var classes = now.stream()
                         .filter(TestClasses.Found::counted)
                         .collect(Collectors.groupingBy(TestClasses.Found::module,
                                                        Collectors.mapping(TestClasses.Found::name,
                                                                           Collectors.toList())));
        var unresolved = exclusions.entrySet()
                                   .stream()
                                   .flatMap(entry -> entry.getValue()
                                                          .plugins()
                                                          .flatMap(plugin -> plugin.unresolved()
                                                                                   .stream())
                                                          .distinct()
                                                          .map(text -> Map.entry(entry.getKey(),
                                                                                 "excludedGroups " + text
                                                                                + " does not resolve: nothing is excluded")));
        var left = now.stream()
                      .filter(found -> !found.counted())
                      .map(found -> Map.entry(found.module(),
                                              found.name()
                                             + ": " + (before.containsKey(found.path())
                                                       ? "counted at the branch point, now "
                                                       : "") + why(file, found)));
        var present = now.stream().map(TestClasses.Found::path).collect(Collectors.toSet());
        var gone = before.values()
                         .stream()
                         .filter(found -> !present.contains(found.path()))
                         .map(found -> Map.entry(found.module(),
                                                 found.name() + ": deleted or renamed"));

        return testReport(classes, grouped(Stream.concat(unresolved, left)), grouped(gone));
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
