package org.pragmatica.temper.v2.agent.memory;

import java.util.Map;
import java.util.Map.Entry;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// `/proc/meminfo` in bytes: `Key:   123 kB` is 123 * 1024, a line without a unit (`HugePages_Total:  0`) is a count. Fields
/// are read by name; a field the text lacks is a failure, never zero.
public record MemInfo(Map<String, Long> fields) {
    private static final String WHAT = "meminfo";
    private static final long KILOBYTE = 1024;

    public MemInfo(Map<String, Long> fields) {
        fields = Map.copyOf(fields);
        this.fields = fields;
        Components.nonNull(this);
    }

    public static Result<MemInfo> memInfo(String text) {
        return HostText.table(text, MemInfo::pair).map(MemInfo::new);
    }

    public Result<Long> field(String key) {
        return HostText.field(WHAT, fields, key);
    }

    private static Result<Entry<String, Long>> pair(String line) {
        var parts = line.trim().split("\\s+");

        return switch (parts.length) {
            case 2 -> entry(parts[0], parts[1], 1);
            case 3 -> parts[2].equals("kB")
                      ? entry(parts[0], parts[1], KILOBYTE)
                      : HostError.Malformed.malformed(WHAT, "unknown unit: " + line).result();
            default -> HostError.Malformed.malformed(WHAT, "not a key and a value: " + line).result();
        };
    }

    private static Result<Entry<String, Long>> entry(String key, String count, long unit) {
        return key.endsWith(":")
               ? HostText.number(WHAT, count).map(value -> Map.entry(key.substring(0, key.length() - 1),
                                                                     value * unit))
               : HostError.Malformed.malformed(WHAT, "key without a colon: " + key).result();
    }
}
