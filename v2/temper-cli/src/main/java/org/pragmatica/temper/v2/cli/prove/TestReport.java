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
/// the classes counted at the branch point whose source is no longer at head (`gone`), the full names of the counted classes (`names`) and of
/// every class of a module that is named as a test, counted or not (`standing`). Exclusions are the head's, applied to both.
public record TestReport(Map<String, List<String>> classes,
                         SortedMap<String, List<String>> notRun,
                         SortedMap<String, List<String>> gone,
                         SortedMap<String, List<String>> unread,
                         Map<String, List<String>> names,
                         Map<String, List<String>> standing) {
    private static TestReport testReport(Map<String, List<String>> classes,
                                         SortedMap<String, List<String>> notRun,
                                         SortedMap<String, List<String>> gone,
                                         SortedMap<String, List<String>> unread,
                                         Map<String, List<String>> names,
                                         Map<String, List<String>> standing) {
        return new TestReport(classes, notRun, gone, unread, names, standing);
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
                                                          module -> Exclusions.exclusions(reactor, file, module)));
        var now = TestClasses.read(head,
                                   (module, path) -> excluded(exclusions, file, module, path),
                                   (module, path) -> leftOut(exclusions, module, path));
        var before = TestClasses.read(branchPoint,
                                      (module, path) -> excluded(exclusions, file, module, path),
                                      (module, path) -> leftOut(exclusions, module, path))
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
                                                       : "") + why(exclusions, file, found)));
        var present = now.stream().map(TestClasses.Found::path).collect(Collectors.toSet());
        var gone = before.values()
                         .stream()
                         .filter(found -> !present.contains(found.path()))
                         .map(found -> Map.entry(found.module(),
                                                 found.name() + ": deleted or renamed"));
        var unread = now.stream()
                        .map(TestClasses.Found::module)
                        .distinct()
                        .flatMap(module -> Option.option(exclusions.get(module))
                                                 .map(found -> found.doubts()
                                                                    .stream()
                                                                    .map(setting -> Map.entry(module, setting)))
                                                 .or(Stream.empty()));
        var names = fullNames(now.stream().filter(TestClasses.Found::counted));
        var standing = fullNames(now.stream());

        return testReport(classes,
                          grouped(Stream.concat(unresolved, left)),
                          grouped(gone),
                          grouped(unread),
                          names,
                          standing);
    }

    private static Map<String, List<String>> fullNames(Stream<TestClasses.Found> found) {
        return found.collect(Collectors.groupingBy(TestClasses.Found::module,
                                                   Collectors.mapping(one -> relative(one.path()).replace('/', '.'),
                                                                      Collectors.toList())));
    }

    private static List<String> excluded(Map<String, Exclusions> exclusions,
                                         ProveFile file,
                                         String module,
                                         String path) {
        var built = Option.option(exclusions.get(module)).map(found -> found.run(relative(path))
                                                                            .tags()).or(List.of());
        var own = file.rule(module).map(rule -> rule.skippedTags()
                                                    .keySet()).or(Collections.emptySet());

        return Stream.concat(built.stream(),
                             own.stream())
                     .toList();
    }

    private static Option<String> leftOut(Map<String, Exclusions> exclusions, String module, String path) {
        return Option.option(exclusions.get(module)).flatMap(found -> found.run(relative(path))
                                                                           .leftOut());
    }

    /// The path under `src/test/java`, without the suffix.
    private static String relative(String path) {
        var relative = TestClasses.underRoot(path);

        return relative.substring(0, relative.lastIndexOf('.'));
    }

    private static String why(Map<String, Exclusions> exclusions, ProveFile file, TestClasses.Found found) {
        return found.why()
                    .map(why -> switch (why) {
            case ABSTRACT -> "abstract class or interface";
            case NO_METHOD -> "no test method recognised";
            case LEFT_OUT -> "left out by " + found.tag().or("");
            case SKIPPED -> skipped(file,
                                    found.module(),
                                    found.tag().or("")) + unsettled(exclusions, found);
        })
                    .or("");
    }

    /// The tag is taken as excluded also where the profile that says so may be inactive; then the line says it.
    private static String unsettled(Map<String, Exclusions> exclusions, TestClasses.Found found) {
        return Option.option(exclusions.get(found.module()))
                     .flatMap(settings -> settings.run(relative(found.path()))
                                                  .unsettled())
                     .map(profile -> " of profile " + profile + ", not known whether active")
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
