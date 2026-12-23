package org.pragmatica.temper.v2.cli.prove;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// The test classes of each module, read from the sources' text: a file under `src/test/java` with a test's name that is no
/// abstract class and no interface, and that holds a test method or names, after `extends` or `implements`, a type that does, at
/// any depth, with no skipped tag on the class or on such a type (JUnit inherits `@Tag`). A class-level tag is one that starts its
/// line; one on a method is indented.
///
/// A supertype is looked up by its simple name: in the class's own module first, else among all modules. One that no test source
/// holds is ignored, so a test method inherited from main code or from a library is not seen. Every declaration of a file is
/// followed, a nested one included: that selects more, never less.
///
/// What this cannot see besides: a tag written any other way than `@Tag("x")` at the start of a line.
public sealed interface TestClasses {
    Pattern SOURCE = Pattern.compile("(?:(?<module>.*?)/)??src/test/java/(?:.*/)?"
                                    + "(?<name>Test[^/]*|[^/]*Test|[^/]*Tests|[^/]*TestCase|[^/]*IT|IT[^/]*|[^/]*ITCase)\\.java");

    Pattern ANY_SOURCE = Pattern.compile("(?:(?<module>.*?)/)??src/test/java/(?:.*/)?(?<name>[^/]+)\\.java");

    Pattern METHOD = Pattern.compile("@(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\\b");

    /// Comments and literals, in one pattern so that a marker inside one of them starts no other.
    Pattern NOT_CODE = Pattern.compile("\"\"\"(?s:.*?)\"\"\""
                                      + "|\"[^\"\\\\\n]*+(?:\\\\.[^\"\\\\\n]*+)*+\""
                                      + "|'(?:\\\\[^'\n]++|[^'\\\\\n])'"
                                      + "|//[^\n]*+"
                                      + "|/\\*[^*]*+\\*++(?:[^/*][^*]*+\\*++)*+/");

    Pattern PARENTHESES = Pattern.compile("\\([^()]*+\\)");
    Pattern GENERICS = Pattern.compile("<[^<>]*+>");
    Pattern DECLARATION = Pattern.compile("(?<![.\\w])(?:class|interface|record|enum)\\s+\\w+(?<header>[^{;]*+)");

    Pattern SUPERTYPES = Pattern.compile("\\b(?:extends|implements)\\b(?<names>.*?)(?=\\bpermits\\b|$)",
                                         Pattern.DOTALL);

    Pattern TYPE = Pattern.compile("\\b[A-Z]\\w*+");

    /// Whether a path in the repository is a test source, named as a test or not: what `byModule` reads.
    static boolean testSource(String path) {
        return ANY_SOURCE.matcher(path).matches();
    }

    /// Whether a path in the repository is named as a test class.
    static boolean candidate(String path) {
        return SOURCE.matcher(path).matches();
    }

    /// `sources` are test sources by path; `skipped` the tags that do not count, per module directory.
    static SortedMap<String, List<String>> byModule(Map<String, String> sources,
                                                    Function<String, List<String>> skipped) {
        var all = sources.entrySet()
                         .stream()
                         .flatMap(entry -> source(entry.getKey(),
                                                  entry.getValue()))
                         .collect(Collectors.groupingBy(Source::name));
        var found = all.values()
                       .stream()
                       .flatMap(List::stream)
                       .filter(source -> candidate(source.path()) && !source.uninstantiable())
                       .filter(source -> counts(chain(source,
                                                      source.module(),
                                                      all,
                                                      new LinkedHashSet<>()),
                                                skipped.apply(source.module())))
                       .collect(Collectors.groupingBy(Source::module,
                                                      TreeMap::new,
                                                      Collectors.mapping(Source::name,
                                                                         Collectors.toList())));

        return Collections.unmodifiableSortedMap(new TreeMap<>(found));
    }

    private static boolean counts(Set<Source> chain, List<String> skipped) {
        return chain.stream()
                    .anyMatch(source -> METHOD.matcher(source.text()).find()) && chain.stream()
                                                                                      .noneMatch(source -> tagged(source.text(),
                                                                                                                  skipped));
    }

    /// The source and every source it extends or implements, each once: a cycle ends.
    private static Set<Source> chain(Source source, String module, Map<String, List<Source>> all, Set<Source> seen) {
        if (seen.add(source)) {
            source.supertypes()
                  .stream()
                  .flatMap(name -> named(name, module, all))
                  .forEach(next -> chain(next, module, all, seen));
        }

        return seen;
    }

    private static Stream<Source> named(String name, String module, Map<String, List<Source>> all) {
        var found = all.getOrDefault(name, List.of());
        var own = found.stream().filter(source -> source.module()
                                                        .equals(module)).toList();

        return own.isEmpty()
               ? found.stream()
               : own.stream();
    }

    private static Stream<Source> source(String path, String text) {
        var code = stripped(PARENTHESES,
                            NOT_CODE.matcher(text).replaceAll(" "));

        return ANY_SOURCE.matcher(path)
                         .results()
                         .map(match -> Source.source(path,
                                                     Option.option(match.group(1)).or(""),
                                                     match.group(2),
                                                     text,
                                                     supertypes(code),
                                                     uninstantiable(match.group(2),
                                                                    code)));
    }

    /// The text with every innermost match removed until none is left, so that nested pairs go too.
    private static String stripped(Pattern pairs, String text) {
        var less = pairs.matcher(text).replaceAll(" ");

        return less.equals(text)
               ? text
               : stripped(pairs, less);
    }

    private static List<String> supertypes(String code) {
        return DECLARATION.matcher(code)
                          .results()
                          .map(declared -> stripped(GENERICS,
                                                    declared.group(1)))
                          .flatMap(header -> SUPERTYPES.matcher(header)
                                                       .results()
                                                       .flatMap(clause -> TYPE.matcher(clause.group(1))
                                                                              .results()
                                                                              .map(MatchResult::group)))
                          .distinct()
                          .toList();
    }

    /// Whether the type the file is named after is an abstract class or an interface.
    private static boolean uninstantiable(String name, String code) {
        return Pattern.compile("(?:\\babstract\\b[^;{}]*?\\bclass|(?<!@)\\binterface)\\s+" + Pattern.quote(name) + "\\b")
                      .matcher(code)
                      .find();
    }

    private static boolean tagged(String text, List<String> tags) {
        return tags.stream()
                   .anyMatch(tag -> Pattern.compile("^@Tag\\(\"" + Pattern.quote(tag) + "\"\\)",
                                                    Pattern.MULTILINE)
                                           .matcher(text)
                                           .find());
    }

    record Source(String path,
                  String module,
                  String name,
                  String text,
                  List<String> supertypes,
                  boolean uninstantiable) {
        static Source source(String path,
                             String module,
                             String name,
                             String text,
                             List<String> supertypes,
                             boolean uninstantiable) {
            return new Source(path, module, name, text, supertypes, uninstantiable);
        }
    }

    record unused() implements TestClasses {}
}
