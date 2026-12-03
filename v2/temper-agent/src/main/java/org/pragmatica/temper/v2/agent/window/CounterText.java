package org.pragmatica.temper.v2.agent.window;

import java.util.Map;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostText;


/// A kernel counter file: one `key number` pair per line (`/proc/vmstat`, `memory.events`). A line that is not a pair is a
/// failure naming the file; a key the file lacks is a failure, never zero.
public sealed interface CounterText {
    static Result<Long> field(String what, String text, String key) {
        return table(what, text).flatMap(counters -> HostText.field(what, counters, key));
    }

    static Result<Map<String, Long>> table(String what, String text) {
        return HostText.table(what, text, line -> pair(what, line));
    }

    private static Result<Map.Entry<String, Long>> pair(String what, String line) {
        var parts = line.trim().split("\\s+");

        return parts.length == 2
               ? HostText.number(what, parts[1]).map(value -> Map.entry(parts[0], value))
               : HostError.Malformed.malformed(what, "not a key and a number: " + line).result();
    }

    record unused() implements CounterText {}
}
