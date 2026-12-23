package org.pragmatica.temper.v2.cli.prove;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.cli.Refusal;


/// Known test seconds of a module or a class, from the repository's timing files: every line a file's pattern matches gives one. A
/// name met again replaces the earlier value, files in path order. `missing` are the files that are not there.
public record Timings(SortedMap<String, Double> seconds, List<String> missing) {
    private static Timings timings(SortedMap<String, Double> seconds, List<String> missing) {
        return new Timings(Collections.unmodifiableSortedMap(seconds), List.copyOf(missing));
    }

    /// `rules` are `prove.json`'s `timings`, `files` the texts of the files that are there.
    public static Result<Timings> read(SortedMap<String, String> rules, Map<String, String> files) {
        var seconds = new TreeMap<String, Double>();
        var missing = rules.keySet().stream().filter(file -> !files.containsKey(file)).toList();
        var lines = rules.entrySet()
                         .stream()
                         .filter(rule -> files.containsKey(rule.getKey()))
                         .flatMap(rule -> matches(Pattern.compile(rule.getValue()),
                                                  files.get(rule.getKey())).map(match -> one(rule.getKey(),
                                                                                             match)))
                         .toList();

        return Result.allOf(lines)
                     .mapError(Refusal::together)
                     .map(timed -> timed.stream()
                                        .collect(Collectors.toMap(Timing::name,
                                                                  Timing::seconds,
                                                                  (_, later) -> later,
                                                                  () -> seconds)))
                     .map(found -> timings(found, missing));
    }

    private static Stream<MatchResult> matches(Pattern pattern, String text) {
        return text.lines()
                   .map(pattern::matcher)
                   .filter(Matcher::find)
                   .map(Matcher::toMatchResult);
    }

    private static Result<Timing> one(String file, MatchResult match) {
        return Number.parseDouble(match.group("seconds"))
                     .filter(Refusal.usage("not a time"),
                             seconds -> Double.isFinite(seconds) && seconds >= 0)
                     .map(seconds -> Timing.timing(match.group("name"),
                                                   seconds))
                     .mapError(_ -> Refusal.usage("timings: " + file + ": not seconds in the line: " + match.group()));
    }

    record Timing(String name, double seconds) {
        static Timing timing(String name, double seconds) {
            return new Timing(name, seconds);
        }
    }
}
