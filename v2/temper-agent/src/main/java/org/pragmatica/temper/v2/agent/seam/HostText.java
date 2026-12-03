package org.pragmatica.temper.v2.agent.seam;

import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.stream.Collectors;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.parse.Number;

import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Result.success;


/// The text the kernel writes under `/proc` and `/sys`, read into numbers: a lone number, and a table of one entry per line.
/// A figure the text does not hold is a failure naming it, never a zero; a table read short is `Unreadable` (its `path` slot
/// names the table).
public sealed interface HostText {
    /// A decimal number: a whole file (`memory.current`, `zfs_arc_max`) or one column of a line.
    static Result<Long> number(String what, String text) {
        return Number.parseLong(text.trim()).mapError(cause -> HostError.Malformed.malformed(what, cause.message()));
    }

    /// The named figure of a table. A table that lacks it was read short: unreadable, never a zero.
    static <V> Result<V> field(String what, Map<String, V> table, String key) {
        return option(table.get(key)).toResult(HostError.Unreadable.unreadable(what,
                                                                               "no field " + key
                                                                              + ", the read is cut short"));
    }

    /// A table: the non-blank lines, each read by `line`; a repeated key keeps its last value. The kernel ends every line of
    /// these files with a line end, so a text that does not was cut short (possibly inside a number, which would read as a
    /// smaller one): unreadable.
    static <V> Result<Map<String, V>> table(String what, String text, Fn1<Result<Entry<String, V>>, String> line) {
        return complete(what, text).flatMap(whole -> rows(whole, line));
    }

    /// The text, when it is empty or ends at a line end.
    static Result<String> complete(String what, String text) {
        return text.isEmpty() || text.endsWith("\n")
               ? success(text)
               : HostError.Unreadable.unreadable(what, "the last line is cut short").result();
    }

    private static <V> Result<Map<String, V>> rows(String text, Fn1<Result<Entry<String, V>>, String> line) {
        return Result.allOf(text.lines().filter(HostText::filled).map(line::apply).toList()).map(HostText::lastWins);
    }

    private static boolean filled(String line) {
        return ! line.isBlank();
    }

    private static <V> Map<String, V> lastWins(List<Entry<String, V>> entries) {
        return entries.stream()
                      .collect(Collectors.toMap(Entry::getKey,
                                                Entry::getValue,
                                                (first, second) -> second));
    }

    record unused() implements HostText {}
}
