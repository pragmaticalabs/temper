package org.pragmatica.temper.v2.cli.prove.adapter;

import java.util.regex.Pattern;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.prove.ProveFile;
import org.pragmatica.temper.v2.cli.prove.ProveFileReader;
import org.pragmatica.temper.v2.cli.prove.Scope;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;


/// `prove.json` read strictly: a field that is not known, a value of the wrong type, a size that is not a positive whole number, a
/// field written twice and text after the value are refusals naming the field.
public sealed interface ProveJson {
    static ProveFileReader proveJson() {
        return text -> text.map(ProveJson::read)
                           .or(() -> Result.success(ProveFile.empty()));
    }

    private static Result<ProveFile> read(String text) {
        if (text.isBlank()) {
            return Refusal.usage("prove.json: the file is empty").result();
        }

        return JsonMapper.jsonMapper()
                         .configure(builder -> builder.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                                                      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS))
                         .build()
                         .readString(text, JsonNode.class)
                         .mapError(cause -> Refusal.usage("prove.json: not JSON: " + cause.message()))
                         .flatMap(root -> file(Field.field("", root)))
                         .mapError(Refusal::together);
    }

    /// The plugin properties that pick the classes by pattern.
    Pattern PICKS_CLASSES = Pattern.compile("(?:surefire|failsafe)\\.(?:excludes|includes|excludesFile|includesFile)");

    String CHOOSES = "must not choose modules: ";
    String WEAKENS = "must not select or skip tests, or ignore failures: ";

    private static Result<ProveFile> file(Field root) {
        return root.object(Set.of("buildFirst",
                                  "arguments",
                                  "skippedTags",
                                  "memoryGiB",
                                  "modules",
                                  "otherFiles",
                                  "readBy",
                                  "documents",
                                  "readersLeftToCI",
                                  "timings"))
                   .flatMap(object -> Result.all(object.texts("buildFirst"),
                                                 object.optional("arguments", ProveJson::arguments),
                                                 object.optional("skippedTags", ProveJson::reasons),
                                                 object.optional("memoryGiB", ProveJson::memory),
                                                 object.optional("modules", ProveJson::modules),
                                                 object.optional("otherFiles", ProveJson::rules),
                                                 object.optional("readBy", ProveJson::listRules),
                                                 object.optional("documents", ProveJson::documents),
                                                 object.optional("timings", ProveJson::timings),
                                                 object.optional("readersLeftToCI", ProveJson::listRules))
                                            .map((first, arguments, tags, memory, modules, others, readers, documents, timings, scanners) -> assembled(first,
                                                                                                                                                       arguments,
                                                                                                                                                       tags,
                                                                                                                                                       memory,
                                                                                                                                                       modules,
                                                                                                                                                       others,
                                                                                                                                                       readers,
                                                                                                                                                       documents,
                                                                                                                                                       timings,
                                                                                                                                                       scanners))
                                            .flatMap(found -> integrationTestsRun(object,
                                                                                  found.arguments()).map(_ -> found)));
    }

    private static ProveFile assembled(List<String> first,
                                       Option<List<String>> arguments,
                                       Option<SortedMap<String, String>> tags,
                                       Option<ProveFile.Memory> memory,
                                       Option<SortedMap<String, ProveFile.ModuleRule>> modules,
                                       Option<List<ProveFile.Rule>> others,
                                       Option<List<ProveFile.Rule>> readers,
                                       Option<List<Scope.DocumentRule>> documents,
                                       Option<SortedMap<String, String>> timings,
                                       Option<List<ProveFile.Rule>> scanners) {
        return ProveFile.proveFile(first,
                                   arguments.or(List.of()),
                                   tags.or(new TreeMap<>()),
                                   memory.or(ProveFile.empty().memory()),
                                   modules.or(new TreeMap<>()),
                                   others.or(List.of()),
                                   readers.or(List.of()),
                                   documents.or(List.of()),
                                   timings.or(new TreeMap<>()),
                                   scanners.or(List.of()));
    }

    private static Result<SortedMap<String, String>> timings(Field field) {
        return field.members()
                    .flatMap(members -> Result.allOf(members.entrySet()
                                                            .stream()
                                                            .map(entry -> entry.getValue()
                                                                               .pattern("name", "seconds")
                                                                               .map(found -> Map.entry(entry.getKey(),
                                                                                                       found)))
                                                            .toList()))
                    .map(ProveJson::sorted);
    }

    private static Result<ProveFile.Memory> memory(Field field) {
        return field.members()
                    .flatMap(members -> Result.allOf(members.entrySet()
                                                            .stream()
                                                            .map(entry -> known(entry.getKey(),
                                                                                entry.getValue()))
                                                            .toList()).flatMap(_ -> sizes(Members.members(field.name(),
                                                                                                          members))));
    }

    private static Result<Field> known(String key, Field value) {
        var named = Set.of("default", "severalModules", "manyModules").contains(key);

        return named || key.startsWith("using:") && key.length() >"using:".length()
               ? Result.success(value)
               : value.unknown();
    }

    private static Result<ProveFile.Memory> sizes(Members object) {
        var using = object.fields()
                          .entrySet()
                          .stream()
                          .filter(entry -> entry.getKey()
                                                .startsWith("using:"))
                          .map(entry -> entry.getValue()
                                             .size()
                                             .map(size -> Map.entry(entry.getKey().substring("using:".length()),
                                                                    size)))
                          .toList();

        return Result.all(object.optional("default", Field::size),
                          object.optional("severalModules", Field::size),
                          object.optional("manyModules", Field::size),
                          Result.allOf(using))
                     .map((standard, several, many, entries) -> ProveFile.Memory.memory(standard,
                                                                                        several,
                                                                                        many,
                                                                                        sorted(entries)));
    }

    private static <T> SortedMap<String, T> sorted(List<Map.Entry<String, T>> entries) {
        return entries.stream()
                      .collect(Collectors.toMap(Map.Entry::getKey,
                                                Map.Entry::getValue,
                                                (first, _) -> first,
                                                TreeMap::new));
    }

    private static Result<SortedMap<String, ProveFile.ModuleRule>> modules(Field field) {
        return field.members()
                    .flatMap(members -> Result.allOf(members.entrySet()
                                                            .stream()
                                                            .map(entry -> module(entry.getValue()).map(rule -> Map.entry(entry.getKey(),
                                                                                                                         rule)))
                                                            .toList()))
                    .map(ProveJson::sorted);
    }

    private static Result<ProveFile.ModuleRule> module(Field field) {
        return field.object(Set.of("shards",
                                   "splitter",
                                   "goal",
                                   "arguments",
                                   "memoryGiB",
                                   "ifOnlyDependent",
                                   "ownJob",
                                   "installFirst",
                                   "skippedTags",
                                   "leaveToCI",
                                   "seconds"))
                    .flatMap(object -> combined(object).flatMap(rule -> consistent(object, rule)));
    }

    private static Result<ProveFile.ModuleRule> combined(Members object) {
        return Result.all(object.optional("shards", Field::size),
                          object.optional("splitter", Field::text),
                          object.optional("goal", ProveJson::goal),
                          object.optional("arguments", ProveJson::arguments),
                          object.optional("memoryGiB", Field::size),
                          object.optional("ifOnlyDependent",
                                          value -> value.only("leave to CI")),
                          object.optional("ownJob", Field::flag),
                          object.optional("installFirst",
                                          value -> value.only("everything")),
                          object.optional("skippedTags", ProveJson::reasons),
                          object.optional("leaveToCI", Field::text),
                          object.optional("seconds", Field::size))
                     .map((shards, splitter, goal, arguments, memory, dependent, own, install, tags, left, seconds) -> ProveFile.ModuleRule.moduleRule(shards,
                                                                                                                                                       splitter,
                                                                                                                                                       goal,
                                                                                                                                                       arguments,
                                                                                                                                                       memory,
                                                                                                                                                       dependent.isPresent(),
                                                                                                                                                       own.or(false),
                                                                                                                                                       install.isPresent(),
                                                                                                                                                       tags.or(new TreeMap<>()),
                                                                                                                                                       left,
                                                                                                                                                       seconds));
    }

    private static Result<ProveFile.ModuleRule> consistent(Members object, ProveFile.ModuleRule rule) {
        var sharded = rule.shards().isPresent();
        var apart = sharded || rule.ownJob();
        var left = rule.leftToCi().isPresent();

        return object.require(rule.shards().map(count -> count >= 2).or(true),
                              "shards",
                              "expected at least 2")
                     .flatMap(_ -> object.require(!sharded || rule.splitter().isPresent(),
                                                  "splitter",
                                                  "required with shards"))
                     .flatMap(_ -> object.require(sharded || rule.splitter().isEmpty(),
                                                  "shards",
                                                  "required with splitter"))
                     .flatMap(_ -> object.require(!sharded || rule.goal().map("test"::equals).or(false),
                                                  "goal",
                                                  "must be \"test\" with shards: a shard is selected by --tests, which selects unit tests only"))
                     .flatMap(_ -> object.require(apart || rule.goal().isEmpty(),
                                                  "goal",
                                                  "needs ownJob or shards"))
                     .flatMap(_ -> object.require(apart || rule.arguments().isEmpty(),
                                                  "arguments",
                                                  "needs ownJob or shards"))
                     .flatMap(_ -> object.require(apart || !rule.installsEverything(),
                                                  "installFirst",
                                                  "needs ownJob or shards"))
                     .flatMap(_ -> object.require(rule.ownJob() || rule.skippedTags().isEmpty(),
                                                  "skippedTags",
                                                  "needs ownJob: the argument applies to every module of a job"))
                     .flatMap(_ -> rule.goal()
                                       .map("test"::equals)
                                       .or(false)
                                   ? Result.success(object)
                                   : integrationTestsRun(object,
                                                         rule.arguments().or(List.of())))
                     .flatMap(_ -> object.require(!left || !apart && rule.skippedTags().isEmpty(),
                                                  "leaveToCI",
                                                  "no test of the module runs, so not with ownJob, shards or skippedTags"))
                     .map(_ -> rule);
    }

    private static Result<String> goal(Field field) {
        return field.text()
                    .flatMap(found -> Set.of("test", "verify").contains(found)
                                      ? Result.success(found)
                                      : field.refused("expected \"test\" or \"verify\""));
    }

    /// No argument may select tests, skip them or let a failed build pass. `skipITs` is looked at apart: whether it skips
    /// anything depends on the goal.
    private static Result<List<String>> arguments(Field field) {
        return field.texts()
                    .flatMap(words -> first(words, ProveJson::weakens).map(word -> field.<List<String>> refused(WEAKENS + word))
                                           .orElse(() -> Option.from(words.stream()
                                                                          .filter(ProveFile::choosesModules)
                                                                          .findFirst()).map(word -> field.<List<String>> refused(CHOOSES + word)))
                                           .or(() -> Result.success(words)));
    }

    /// Where the goal reaches the integration tests, nothing may skip them.
    private static Result<Members> integrationTestsRun(Members object, List<String> words) {
        var skip = first(words, ProveJson::skipsIntegrationTests);

        return object.require(skip.isEmpty(), "arguments", WEAKENS + skip.or(""));
    }

    private static Option<String> first(List<String> words, BiPredicate<List<String>, Integer> found) {
        return Option.from(IntStream.range(0,
                                           words.size())
                                    .filter(index -> found.test(words, index))
                                    .mapToObj(words::get)
                                    .findFirst());
    }

    private static boolean weakens(List<String> words, int index) {
        var defined = defined(words, index).split("=", 2);
        var name = defined[0].strip();

        return Set.of("-fn", "--fail-never", "-fae", "--fail-at-end").contains(words.get(index)) || skips(defined) && (name.endsWith("skipTests") || name.startsWith("maven.test.skip") || name.endsWith("maven.test.skip")) || ignoresFailures(defined) || PICKS_CLASSES.matcher(name).matches() || name.equals("test") || name.endsWith(".test") || name.toLowerCase(Locale.ROOT)
                                                                                                                                                                                                                                                                                                                                                          .endsWith("groups");
    }

    private static boolean skipsIntegrationTests(List<String> words, int index) {
        var defined = defined(words, index).split("=", 2);

        return skips(defined) && defined[0].strip()
                                        .endsWith("skipITs");
    }

    private static boolean ignoresFailures(String[] defined) {
        var name = defined[0].strip();

        return skips(defined) && (name.endsWith("testFailureIgnore") || name.endsWith("test.failure.ignore"));
    }

    /// Every value of a skip property but `false` may leave tests out.
    private static boolean skips(String[] defined) {
        return defined.length == 1 || !defined[1].strip()
                                              .equals("false");
    }

    /// The property the word at that index defines, empty when it defines none.
    private static String defined(List<String> words, int index) {
        var word = words.get(index);

        if (word.equals("-D") || word.equals("--define")) {
            return words.stream()
                        .skip(index + 1L)
                        .findFirst()
                        .orElse("");
        }

        if (word.startsWith("--define=")) {
            return word.substring("--define=".length());
        }

        return word.startsWith("-D")
               ? word.substring(2)
               : "";
    }

    private static Result<SortedMap<String, String>> reasons(Field field) {
        return field.members()
                    .flatMap(members -> Result.allOf(members.entrySet()
                                                            .stream()
                                                            .map(entry -> entry.getValue()
                                                                               .text()
                                                                               .map(why -> Map.entry(entry.getKey(),
                                                                                                     why)))
                                                            .toList()))
                    .map(ProveJson::sorted);
    }

    /// The rules in file order: the first that matches wins.
    private static Result<List<ProveFile.Rule>> rules(Field field) {
        return field.members()
                    .flatMap(members -> Result.allOf(members.entrySet()
                                                            .stream()
                                                            .map(entry -> entry.getValue()
                                                                               .text()
                                                                               .map(module -> ProveFile.Rule.rule(entry.getKey(),
                                                                                                                  module)))
                                                            .toList()));
    }

    /// As `rules`, where a pattern names one module or a list of them.
    private static Result<List<ProveFile.Rule>> listRules(Field field) {
        return field.members()
                    .flatMap(members -> Result.allOf(members.entrySet()
                                                            .stream()
                                                            .map(entry -> entry.getValue()
                                                                               .oneOrMore()
                                                                               .map(modules -> rulesOf(entry.getKey(),
                                                                                                       modules)))
                                                            .toList()))
                    .map(rules -> rules.stream()
                                       .flatMap(List::stream)
                                       .toList());
    }

    private static List<ProveFile.Rule> rulesOf(String glob, List<String> modules) {
        return modules.stream()
                      .map(module -> ProveFile.Rule.rule(glob, module))
                      .toList();
    }

    /// In file order: the first pattern that matches a path decides; an empty list says that no module reads it.
    private static Result<List<Scope.DocumentRule>> documents(Field field) {
        return field.members()
                    .flatMap(members -> Result.allOf(members.entrySet()
                                                            .stream()
                                                            .map(entry -> document(entry.getKey(),
                                                                                   entry.getValue()))
                                                            .toList()));
    }

    /// A pattern that can match code or a build input is refused.
    private static Result<Scope.DocumentRule> document(String glob, Field readers) {
        if (!documentsOnly(glob)) {
            return readers.refused("expected a pattern of .md, .adoc or .rst files outside src, .temper and .mvn");
        }

        return readers.texts()
                      .map(modules -> Scope.DocumentRule.documentRule(glob, modules));
    }

    private static boolean documentsOnly(String glob) {
        var segments = List.of(glob.split("/", -1));

        return Stream.of(".md", ".adoc", ".rst").anyMatch(segments.getLast()::endsWith)
               && !segments.contains("src")
               && Stream.of(".temper/", ".mvn/").noneMatch(glob::startsWith);
    }

    /// A value and the name a refusal gives it.
    record Field(String name, JsonNode node) {
        static Field field(String name, JsonNode node) {
            return new Field(name, node);
        }

        <T> Result<T> refused(String what) {
            var where = name.isEmpty()
                        ? ""
                        : name + ": ";

            return Refusal.usage("prove.json: " + where + what).result();
        }

        <T> Result<T> unknown() {
            return refused("unknown field");
        }

        private String child(String key) {
            return name.isEmpty()
                   ? key
                   : name + "." + key;
        }

        /// The members of an object in file order.
        Result<Map<String, Field>> members() {
            if (!node.isObject()) {
                return refused("expected an object");
            }

            return Result.success(node.properties()
                                      .stream()
                                      .collect(Collectors.toMap(Map.Entry::getKey,
                                                                entry -> field(child(entry.getKey()),
                                                                               entry.getValue()),
                                                                (first, _) -> first,
                                                                LinkedHashMap::new)));
        }

        Result<Members> object(Set<String> known) {
            return members().flatMap(members -> Result.allOf(members.entrySet()
                                                                    .stream()
                                                                    .filter(entry -> !known.contains(entry.getKey()))
                                                                    .map(entry -> entry.getValue()
                                                                                       .<Field> unknown())
                                                                    .toList()).map(_ -> Members.members(name, members)));
        }

        Result<String> text() {
            return node.isString() && !node.asString()
                                           .isEmpty()
                   ? Result.success(node.asString())
                   : refused("expected a text");
        }

        /// One module or a list of them, at least one.
        Result<List<String>> oneOrMore() {
            if (!node.isArray()) {
                return text().map(single -> List.of(single));
            }

            return node.isEmpty()
                   ? refused("expected at least one module")
                   : texts();
        }

        /// A regular expression that has the named groups.
        Result<String> pattern(String... groups) {
            return text().flatMap(found -> Result.lift(failure -> Refusal.usage("prove.json: " + name
                                                                               + ": not a pattern: " + found),
                                                       () -> Pattern.compile(found))
                                                 .flatMap(compiled -> compiled.namedGroups()
                                                                              .keySet()
                                                                              .containsAll(List.of(groups))
                                                                      ? Result.success(found)
                                                                      : refused("expected the groups " + String.join(" and ",
                                                                                                                     groups))));
        }

        Result<String> only(String allowed) {
            return text().flatMap(found -> found.equals(allowed)
                                           ? Result.success(found)
                                           : refused("expected \"" + allowed + "\""));
        }

        Result<Integer> size() {
            return node.isInt() && node.intValue() > 0
                   ? Result.success(node.intValue())
                   : refused("expected a positive whole number");
        }

        Result<Boolean> flag() {
            return node.isBoolean()
                   ? Result.success(node.booleanValue())
                   : refused("expected true or false");
        }

        Result<List<String>> texts() {
            if (!node.isArray()) {
                return refused("expected a list");
            }

            return Result.allOf(IntStream.range(0,
                                                node.size())
                                         .mapToObj(index -> field(name + "[" + index + "]",
                                                                  node.get(index)).text())
                                         .toList());
        }
    }

    record Members(String name, Map<String, Field> fields) {
        static Members members(String name, Map<String, Field> fields) {
            return new Members(name, fields);
        }

        <T> Result<Option<T>> optional(String key, Function<Field, Result<T>> read) {
            return Option.option(fields.get(key))
                         .map(field -> read.apply(field)
                                           .map(Option::some))
                         .or(() -> Result.success(Option.none()));
        }

        Result<List<String>> texts(String key) {
            return optional(key, Field::texts).map(found -> found.or(List.of()));
        }

        Result<Members> require(boolean holds, String key, String what) {
            return holds
                   ? Result.success(this)
                   : Refusal.usage("prove.json: " + name + "." + key + ": " + what).result();
        }
    }

    record unused() implements ProveJson {}
}
