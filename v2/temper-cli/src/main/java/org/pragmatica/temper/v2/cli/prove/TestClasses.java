package org.pragmatica.temper.v2.cli.prove;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;


/// The test classes of each module, read from the sources' text: a file under `src/test/java` with a test's name that holds a test
/// method and has no skipped tag on the class. A class-level tag is one that starts its line; one on a method is indented.
///
/// What this cannot see: a test method inherited from another file, and a tag written any other way than `@Tag("x")` at the start of
/// a line.
public sealed interface TestClasses {
    Pattern SOURCE = Pattern.compile("(?:(?<module>.*?)/)??src/test/java/(?:.*/)?"
                                    + "(?<name>Test[^/]*|[^/]*Test|[^/]*Tests|[^/]*TestCase|[^/]*IT|IT[^/]*|[^/]*ITCase)\\.java");

    Pattern METHOD = Pattern.compile("@(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\\b");

    /// Whether a path in the repository is named as a test class.
    static boolean candidate(String path) {
        return SOURCE.matcher(path).matches();
    }

    /// `sources` are candidates by path; `skipped` the tags that do not count, per module directory.
    static SortedMap<String, List<String>> byModule(Map<String, String> sources,
                                                    Function<String, List<String>> skipped) {
        var found = sources.entrySet()
                           .stream()
                           .filter(entry -> METHOD.matcher(entry.getValue()).find())
                           .flatMap(entry -> SOURCE.matcher(entry.getKey())
                                                   .results()
                                                   .map(match -> Source.source(match.group(1) == null
                                                                               ? ""
                                                                               : match.group(1),
                                                                               match.group(2),
                                                                               entry.getValue())))
                           .filter(source -> !tagged(source.text(),
                                                     skipped.apply(source.module())))
                           .collect(Collectors.groupingBy(Source::module,
                                                          TreeMap::new,
                                                          Collectors.mapping(Source::name,
                                                                             Collectors.toList())));

        return Collections.unmodifiableSortedMap(new TreeMap<>(found));
    }

    private static boolean tagged(String text, List<String> tags) {
        return tags.stream()
                   .anyMatch(tag -> Pattern.compile("^@Tag\\(\"" + Pattern.quote(tag) + "\"\\)",
                                                    Pattern.MULTILINE)
                                           .matcher(text)
                                           .find());
    }

    record Source(String module, String name, String text) {
        static Source source(String module, String name, String text) {
            return new Source(module, name, text);
        }
    }

    record unused() implements TestClasses {}
}
