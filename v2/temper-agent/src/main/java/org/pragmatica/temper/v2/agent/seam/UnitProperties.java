package org.pragmatica.temper.v2.agent.seam;

import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.parse.DateTime;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Result.success;


/// The `KEY=value` text of `systemctl show` for one unit, read once and by one parser (C-S2-PARSE: with `Grammar` and `HostText`
/// the only readers of host text). `systemctl` is run with standard error merged into standard output, so a line that is not a
/// property is a message from the tool, and a read that holds one is unreadable: never a property that is absent. The same for
/// an empty output (a unit has properties), a last line that has no line end (the text was cut short), a repeated key (two
/// readings of one property are not one reading) and a requested key that is missing. The values are the tool's text: an
/// empty value is a value (`ExecMainExitTimestamp=` is a main process that has not exited).
///
/// MARKED GUESSES: a timestamp is read as `systemctl show --timestamp=utc` prints it, `Fri 2026-12-04 20:44:59 UTC` (an empty
/// value is none); the hosts do not confirm the spelling yet (design D:797 "unverified on the hosts: C1, C8").
public record UnitProperties(Map<String, String> values) {
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("EEE yyyy-MM-dd HH:mm:ss 'UTC'",
                                                                                   Locale.ROOT);

    private static final Pattern SPAN_PART = Pattern.compile("(\\d+(?:\\.\\d+)?)([a-z]+)");

    /// The nanoseconds of each unit `systemctl` prints a span in (`format_timespan`, systemd.time(7)).
    private static final Map<String, Long> SPAN_UNITS = Map.of("us",
                                                               1_000L,
                                                               "ms",
                                                               1_000_000L,
                                                               "s",
                                                               1_000_000_000L,
                                                               "min",
                                                               60_000_000_000L,
                                                               "h",
                                                               3_600_000_000_000L,
                                                               "d",
                                                               86_400_000_000_000L);

    private static final String WHAT = "systemctl show";
    /// A double-quoted item of a list property (a value with a space). The loop is possessive: a greedy one takes a stack frame per
    /// character, and the `MAVEN_ARGS` of a job is thousands of them on the agent's 512k stack.
    private static final Pattern QUOTED = Pattern.compile("\"(?:\\\\.|[^\"\\\\])*+\"");

    public UnitProperties(Map<String, String> values) {
        this.values = Map.copyOf(values);
        Components.nonNull(this);
    }

    private record Entry(String key, String value) {}

    /// The properties of one `show` output, every line a `KEY=value` and every line ended.
    public static Result<UnitProperties> unitProperties(String output) {
        return Verify.ensure(output,
                             Verify.Is::present,
                             HostError.Malformed.malformed(WHAT, "the output is empty"))
                     .flatMap(UnitProperties::ended)
                     .flatMap(UnitProperties::entries)
                     .flatMap(UnitProperties::distinct);
    }

    /// The text of a property the read must hold (an empty value is the text).
    public Result<String> text(String key) {
        return Option.option(values.get(key)).toResult(HostError.Malformed.malformed(WHAT,
                                                                                     "property " + key + " is missing"));
    }

    /// The items of a space-separated list property (`Environment=`). A quoted item is left out whole, so text inside a value is never
    /// read as an item of its own.
    public Result<List<String>> plainItems(String key) {
        return text(key).map(value -> Arrays.asList(QUOTED.matcher(value).replaceAll("").split(" ")));
    }

    /// A property that is a whole number.
    public Result<Integer> integer(String key) {
        return text(key).flatMap(value -> Number.parseInt(value).mapError(cause -> HostError.Malformed.malformed(WHAT,
                                                                                                                 "property " + key
                                                                                                                + " is not a whole number: " + value)));
    }

    /// A timestamp property: none when it is empty (the event has not happened), the instant otherwise.
    public Result<Option<UtcInstant>> instant(String key) {
        return text(key).flatMap(value -> value.isEmpty()
                                          ? success(Option.<UtcInstant> none())
                                          : timestamp(key, value).map(Option::some));
    }

    /// A time-span property as `systemctl show` prints it (`TimeoutStopUSec=1min 30s`, `30s`, `500ms`): none for `infinity` (no bound), the span otherwise. A part with a unit this parser has no row for is unreadable, never a guessed span.
    public Result<Option<Duration>> span(String key) {
        return text(key).flatMap(value -> "infinity".equals(value)
                                          ? success(Option.<Duration> none())
                                          : parts(key, value).map(Option::some));
    }

    private static Result<Duration> parts(String key, String value) {
        return Arrays.stream(value.split(" "))
                     .map(part -> part(key, value, part))
                     .reduce(success(Duration.ZERO),
                             (sofar, next) -> sofar.flatMap(total -> next.map(total::plus)),
                             (first, second) -> first);
    }

    private static Result<Duration> part(String key, String value, String part) {
        var matched = SPAN_PART.matcher(part);

        return matched.matches() && SPAN_UNITS.containsKey(matched.group(2))
               ? success(Duration.ofNanos(Math.round(Double.parseDouble(matched.group(1)) * SPAN_UNITS.get(matched.group(2)))))
               : HostError.Malformed.malformed(WHAT, "property " + key + " is not a time span: " + value).result();
    }

    private static Result<UtcInstant> timestamp(String key, String value) {
        return DateTime.parseLocalDateTime(value, TIMESTAMP)
                       .mapError(cause -> HostError.Malformed.malformed(WHAT,
                                                                        "property " + key
                                                                       + " is not a UTC timestamp: " + value))
                       .map(time -> time.toInstant(ZoneOffset.UTC))
                       .flatMap(UtcInstant::utcInstant);
    }

    private static Result<String> ended(String output) {
        return Verify.ensure(output,
                             text -> text.endsWith("\n"),
                             HostError.Malformed.malformed(WHAT,
                                                           "the last line has no line end: the output was cut short"));
    }

    private static Result<List<Entry>> entries(String output) {
        var lines = output.split("\n", -1);

        return sequence(Arrays.stream(lines, 0, lines.length - 1).map(UnitProperties::entry));
    }

    /// The texts of the properties the read must hold, in the order asked: the first one missing is the fault, as itself (an
    /// `allOf` would wrap even one fault in a composite).
    public Result<List<String>> texts(List<String> keys) {
        return sequence(keys.stream().map(this::text));
    }

    private static <T> Result<List<T>> sequence(Stream<Result<T>> results) {
        return results.reduce(success(List.<T> of()),
                              (sofar, next) -> sofar.flatMap(list -> next.map(item -> Stream.concat(list.stream(),
                                                                                                    Stream.of(item))
                                                                                            .toList())),
                              (first, second) -> first);
    }

    private static Result<Entry> entry(String line) {
        var at = line.indexOf('=');

        return at > 0 && isKey(line.substring(0, at))
               ? success(new Entry(line.substring(0, at), line.substring(at + 1)))
               : HostError.Malformed.malformed(WHAT, "not a KEY=value line: " + line).result();
    }

    private static boolean isKey(String key) {
        return Character.isLetter(key.charAt(0)) && key.chars()
                                                       .allMatch(Character::isLetterOrDigit);
    }

    private static Result<UnitProperties> distinct(List<Entry> entries) {
        var keys = entries.stream().map(Entry::key).collect(Collectors.toSet());

        return keys.size() == entries.size()
               ? success(new UnitProperties(entries.stream().collect(Collectors.toMap(Entry::key, Entry::value))))
               : HostError.Malformed.malformed(WHAT, "a property is repeated").result();
    }
}
