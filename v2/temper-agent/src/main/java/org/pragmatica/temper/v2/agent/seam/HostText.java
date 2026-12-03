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


/// The text the kernel writes under `/proc` and `/sys`, read into numbers: a lone number, and a table of one entry per line.
/// A figure the text does not hold is a failure naming it, never a zero.
public sealed interface HostText {
    /// A decimal number: a whole file (`memory.current`, `zfs_arc_max`) or one column of a line.
    static Result<Long> number(String what, String text) {
        return Number.parseLong(text.trim()).mapError(cause -> HostError.Malformed.malformed(what, cause.message()));
    }

    /// The named figure of a table.
    static Result<Long> field(String what, Map<String, Long> table, String key) {
        return option(table.get(key)).toResult(HostError.Malformed.malformed(what, "no field " + key));
    }

    /// A table: the non-blank lines, each read by `line`; a repeated key keeps its last value.
    static Result<Map<String, Long>> table(String text, Fn1<Result<Entry<String, Long>>, String> line) {
        return Result.allOf(text.lines().filter(HostText::filled).map(line::apply).toList()).map(HostText::lastWins);
    }

    private static boolean filled(String line) {
        return ! line.isBlank();
    }

    private static Map<String, Long> lastWins(List<Entry<String, Long>> entries) {
        return entries.stream()
                      .collect(Collectors.toMap(Entry::getKey,
                                                Entry::getValue,
                                                (first, second) -> second));
    }

    record unused() implements HostText {}
}
