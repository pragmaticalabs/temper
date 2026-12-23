package org.pragmatica.temper.v2.cli.prove;

import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// The test classes of each module, read from the sources' text: a file under `src/test/java` with a test's name that is no
/// abstract class and no interface, holds a test method or names, after `extends` or `implements`, a type that does, at any
/// depth, and carries no excluded tag. Every such name that is not counted is reported with why.
///
/// A supertype is looked up by its simple name: in the class's own module first, else among all modules. One that no test source
/// holds is ignored, so a test method inherited from main code or from a library is not seen. Methods are followed through every
/// declaration of a file, which selects more. A tag is taken only from the type the file is named after and, at any depth, from
/// its supertypes that resolve to exactly one source and are named so that it is certain to be that one: unqualified, and
/// imported from there or in the same package.
///
/// Limits, each of which leaves a class counted that Maven may skip: a tag written through a composed annotation (`@SlowTest`),
/// given as a constant, or held by a supertype that does not resolve with certainty to one source. The names that make a file a test are fixed
/// (`Test*`, `*Test`, `*Tests`, `*TestCase`, `*IT`, `IT*`, `*ITCase`): a build that includes others is not read.
public sealed interface TestClasses {
    Pattern SOURCE = Pattern.compile("(?:(?<module>.*?)/)??src/test/java/(?:.*/)?"
                                    + "(?<name>Test[^/]*|[^/]*Test|[^/]*Tests|[^/]*TestCase|[^/]*IT|IT[^/]*|[^/]*ITCase)\\.java");

    Pattern ANY_SOURCE = Pattern.compile("(?:(?<module>.*?)/)??src/test/java/(?:.*/)?(?<name>[^/]+)\\.java");

    Pattern METHOD = Pattern.compile("@(?:\\w+\\.)*+(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\\b");

    /// Comments and literals, in one pattern so that a marker inside one of them starts no other. A text block ends at the first
    /// three quotes that no backslash escapes.
    Pattern NOT_CODE = Pattern.compile("\"\"\"(?:[^\"\\\\]++|\\\\(?s:.)|\"(?!\"\"))*+\"\"\""
                                      + "|\"[^\"\\\\\n]*+(?:\\\\.[^\"\\\\\n]*+)*+\""
                                      + "|'(?:\\\\[^'\n]++|[^'\\\\\n])'"
                                      + "|//[^\n]*+"
                                      + "|/\\*[^*]*+\\*++(?:[^/*][^*]*+\\*++)*+/");

    /// A string that can be a tag's name; it holds no bracket, so it may stay in the code.
    Pattern NAME = Pattern.compile("\"[\\w.-]*+\"");

    Pattern TAG = Pattern.compile("@(?:\\w+\\.)*+Tag\\s*\\(\\s*(?:value\\s*=\\s*)?\"([\\w.-]*+)\"\\s*\\)");

    Pattern MARKED = Pattern.compile("#tag:([\\w.-]*+)#");
    Pattern PARENTHESES = Pattern.compile("\\([^()]*+\\)");
    Pattern GENERICS = Pattern.compile("<[^<>]*+>");
    Pattern DECLARATION = Pattern.compile("(?<![.\\w])(?:class|interface|record|enum)\\s+\\w+(?<header>[^{;]*+)");

    Pattern SUPERTYPES = Pattern.compile("\\b(?:extends|implements)\\b(?<names>.*?)(?=\\bpermits\\b|$)",
                                         Pattern.DOTALL);

    Pattern TYPE = Pattern.compile("\\b[A-Z]\\w*+");
    /// A type written with its package or its outer type: which source it is, the name alone does not say.
    Pattern QUALIFIED = Pattern.compile("\\b\\w++(?:\\s*+\\.\\s*+\\w++)++");
    Pattern IMPORT = Pattern.compile("(?m)^\\s*+import\\s++(?!static\\b)([\\w.]++(?:\\*)?+)\\s*+;");
    Pattern PACKAGE = Pattern.compile("(?m)^\\s*+package\\s++([\\w.]++)\\s*+;");

    /// Whether a path in the repository is a test source, named as a test or not: what `byModule` reads.
    static boolean testSource(String path) {
        return ANY_SOURCE.matcher(path).matches();
    }

    /// Whether a path in the repository is named as a test class.
    static boolean candidate(String path) {
        return SOURCE.matcher(path).matches();
    }

    /// `sources` are test sources by path; `excluded` the tags that do not count, per module directory. The counted classes of
    /// each module.
    static SortedMap<String, List<String>> byModule(Map<String, String> sources,
                                                    Function<String, List<String>> excluded) {
        var found = read(sources,
                         (module, _) -> excluded.apply(module)).stream()
                        .filter(Found::counted)
                        .collect(Collectors.groupingBy(Found::module,
                                                       TreeMap::new,
                                                       Collectors.mapping(Found::name,
                                                                          Collectors.toList())));

        return Collections.unmodifiableSortedMap(new TreeMap<>(found));
    }

    /// Every source named as a test, counted or not; `excluded` gives the tags for a module's class by its class file's path
    /// without the suffix.
    static List<Found> read(Map<String, String> sources, BiFunction<String, String, List<String>> excluded) {
        return read(sources, excluded, (_, _) -> Option.none());
    }

    /// `leftOut` gives the setting that leaves a module's class at such a path out of its job.
    static List<Found> read(Map<String, String> sources,
                            BiFunction<String, String, List<String>> excluded,
                            BiFunction<String, String, Option<String>> leftOut) {
        var all = sources.entrySet()
                         .stream()
                         .flatMap(entry -> source(entry.getKey(),
                                                  entry.getValue()))
                         .collect(Collectors.groupingBy(Source::name));

        return all.values()
                  .stream()
                  .flatMap(List::stream)
                  .filter(source -> candidate(source.path()))
                  .sorted(Comparator.comparing(Source::path))
                  .map(source -> found(source,
                                       all,
                                       excluded.apply(source.module(),
                                                      source.classFile()),
                                       leftOut.apply(source.module(),
                                                     source.classFile())))
                  .toList();
    }

    private static Found found(Source source,
                               Map<String, List<Source>> all,
                               List<String> excluded,
                               Option<String> leftOut) {
        if (source.uninstantiable()) {
            return Found.found(source, Option.some(Why.ABSTRACT), Option.none());
        }

        var methods = chain(source, source.module(), all, new LinkedHashSet<>(), false);

        if (methods.stream().noneMatch(Source::tests)) {
            return Found.found(source, Option.some(Why.NO_METHOD), Option.none());
        }

        if (leftOut.isPresent()) {
            return Found.found(source, Option.some(Why.LEFT_OUT), leftOut);
        }

        var tags = chain(source,
                         source.module(),
                         all,
                         new LinkedHashSet<>(),
                         true).stream()
                        .flatMap(next -> next.tags()
                                             .stream())
                        .toList();
        var skipping = Option.from(tags.stream().filter(excluded::contains).findFirst());

        return Found.found(source, skipping.map(_ -> Why.SKIPPED), skipping);
    }

    /// The source and every source it extends or implements, each once: a cycle ends. `tagged` follows only what the file's
    /// own type names, and only where the name is one source and is certain to be that one.
    private static Set<Source> chain(Source source,
                                     String module,
                                     Map<String, List<Source>> all,
                                     Set<Source> seen,
                                     boolean tagged) {
        if (seen.add(source)) {
            (tagged
             ? source.own()
             : source.supertypes()).stream()
                                   .map(name -> named(name, module, all))
                                   .filter(found -> !tagged || found.size() == 1)
                                   .flatMap(List::stream)
                                   .filter(next -> !tagged || seenBy(source, next))
                                   .forEach(next -> chain(next, module, all, seen, tagged));
        }

        return seen;
    }

    /// A single-type import decides; without one the type is in the same package or in one imported whole.
    private static boolean seenBy(Source source, Source supertype) {
        var imported = source.imports().stream().filter(found -> found.endsWith("." + supertype.name())).toList();

        if (!imported.isEmpty()) {
            return imported.contains(qualified(supertype.packageName(), supertype.name()));
        }

        return supertype.packageName()
                        .equals(source.packageName()) || source.imports()
                                                               .contains(qualified(supertype.packageName(),
                                                                                   "*"));
    }

    private static String qualified(String packageName, String name) {
        return packageName.isEmpty()
               ? name
               : packageName + "." + name;
    }

    /// The path under its test source root: the first `src/test/java/`, where the module's directory ends in SOURCE too.
    private static String underRoot(String path) {
        var root = "src/test/java/";

        return path.substring(path.indexOf(root) + root.length());
    }

    /// The package the source declares: the compiler puts the class there, whatever folder the source is in. A source without
    /// a package line is taken by its folder.
    private static String packageName(String path, String code) {
        return Option.from(PACKAGE.matcher(code).results().map(found -> found.group(1)).findFirst()).or(folder(path));
    }

    private static String folder(String path) {
        var relative = underRoot(path);
        var end = relative.lastIndexOf('/');

        return end < 0
               ? ""
               : relative.substring(0, end)
                         .replace('/', '.');
    }

    private static List<String> imports(String code) {
        return IMPORT.matcher(code)
                     .results()
                     .map(found -> found.group(1))
                     .toList();
    }

    private static List<Source> named(String name, String module, Map<String, List<Source>> all) {
        var found = all.getOrDefault(name, List.of());
        var own = found.stream().filter(source -> source.module()
                                                        .equals(module)).toList();

        return own.isEmpty()
               ? found
               : own;
    }

    private static Stream<Source> source(String path, String text) {
        var readable = NOT_CODE.matcher(text).replaceAll(match -> NAME.matcher(match.group()).matches()
                                                                  ? Matcher.quoteReplacement(match.group())
                                                                  : " ");
        var code = stripped(PARENTHESES,
                            TAG.matcher(readable).replaceAll(" #tag:$1# "));

        return ANY_SOURCE.matcher(path)
                         .results()
                         .map(match -> Source.source(path,
                                                     Option.option(match.group(1)).or(""),
                                                     match.group(2),
                                                     METHOD.matcher(code).find(),
                                                     supertypes(code),
                                                     header(match.group(2),
                                                            code),
                                                     uninstantiable(match.group(2),
                                                                    code),
                                                     packageName(path, code),
                                                     imports(code)));
    }

    /// The annotations and the declaration of the type at the top level that the file is named after.
    private static Header header(String name, String code) {
        var declared = Option.from(Pattern.compile("(?<![.\\w])(?:class|interface|record|enum)\\s+" + Pattern.quote(name)
                                                  + "\\b(?<header>[^{;]*+)")
                                          .matcher(code)
                                          .results()
                                          .filter(found -> depth(code.substring(0,
                                                                                found.start())) == 0)
                                          .findFirst());

        return declared.map(found -> Header.header(annotations(code.substring(0,
                                                                              found.start())),
                                                   named(QUALIFIED.matcher(stripped(GENERICS,
                                                                                    found.group(1))).replaceAll(" "))))
                       .or(Header.header(List.of(),
                                         List.of()));
    }

    private static long depth(String before) {
        return before.chars()
                     .filter(found -> found == '{')
                     .count() - before.chars()
                                      .filter(found -> found == '}')
                                      .count();
    }

    private static List<String> annotations(String before) {
        var start = Math.max(before.lastIndexOf(';'), before.lastIndexOf('}'));

        return MARKED.matcher(before.substring(start + 1))
                     .results()
                     .map(match -> match.group(1))
                     .toList();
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
                          .flatMap(declared -> named(declared.group(1)).stream())
                          .distinct()
                          .toList();
    }

    /// The types a declaration's header extends or implements.
    private static List<String> named(String header) {
        return SUPERTYPES.matcher(stripped(GENERICS, header))
                         .results()
                         .flatMap(clause -> TYPE.matcher(clause.group(1))
                                                .results()
                                                .map(MatchResult::group))
                         .distinct()
                         .toList();
    }

    /// Whether the type the file is named after is an abstract class or an interface.
    private static boolean uninstantiable(String name, String code) {
        return Pattern.compile("(?:\\babstract\\b[^;{}]*?\\bclass|(?<!@)\\binterface)\\s+" + Pattern.quote(name) + "\\b")
                      .matcher(code)
                      .find();
    }

    enum Why {
        SKIPPED,
        ABSTRACT,
        NO_METHOD,
        LEFT_OUT
    }

    /// A source named as a test: `why` it is not counted; `tag` is the tag of a skipped one, the setting of a left-out one.
    record Found(String path, String module, String name, String fullName, Option<Why> why, Option<String> tag) {
        static Found found(Source source, Option<Why> why, Option<String> tag) {
            return new Found(source.path(),
                             source.module(),
                             source.name(),
                             qualified(source.packageName(), source.name()),
                             why,
                             tag);
        }

        String classFile() {
            return fullName.replace('.', '/');
        }

        boolean counted() {
            return why.isEmpty();
        }
    }

    record Header(List<String> tags, List<String> supertypes) {
        static Header header(List<String> tags, List<String> supertypes) {
            return new Header(tags, supertypes);
        }
    }

    record Source(String path,
                  String module,
                  String name,
                  boolean tests,
                  List<String> supertypes,
                  Header header,
                  boolean uninstantiable,
                  String packageName,
                  List<String> imports) {
        static Source source(String path,
                             String module,
                             String name,
                             boolean tests,
                             List<String> supertypes,
                             Header header,
                             boolean uninstantiable,
                             String packageName,
                             List<String> imports) {
            return new Source(path, module, name, tests, supertypes, header, uninstantiable, packageName, imports);
        }

        /// Where its class file is under the root, without the suffix.
        String classFile() {
            return qualified(packageName, name).replace('.', '/');
        }

        List<String> tags() {
            return header.tags();
        }

        List<String> own() {
            return header.supertypes();
        }
    }

    record unused() implements TestClasses {}
}
