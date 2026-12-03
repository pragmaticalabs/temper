package org.pragmatica.temper.v2.agent.memory;

import java.util.Map;
import java.util.Map.Entry;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Result.success;


/// `/proc/meminfo`: `Key:   123 kB` is a byte figure, 123 * 1024 (a figure that does not fit as bytes is refused, never
/// wrapped: the `Math.multiplyExact` rule), and a line without a unit (`HugePages_Total:  0`) is a count. A key is read as bytes only when
/// its line carried the `kB` unit; a byte key without it is refused, never read as a count of bytes. Fields are read by name;
/// a field the text lacks, or a text cut short, is `Unreadable`, never zero.
public record MemInfo(Map<String, Reading> fields) {
    private static final String WHAT = "meminfo";
    private static final long KILOBYTE = 1024;

    /// One line's figure: `value` in bytes when `sized` (the line had `kB`), else the bare count.
    public record Reading(long value, boolean sized) {
        public Reading(long value, boolean sized) {
            this.value = value;
            this.sized = sized;
            Components.nonNull(this);
        }

        public static Reading reading(long value, boolean sized) {
            return new Reading(value, sized);
        }

        Result<Long> bytes(String key) {
            return sized
                   ? success(value)
                   : HostError.Malformed.malformed(WHAT, key + " has no kB unit").result();
        }
    }

    public MemInfo(Map<String, Reading> fields) {
        fields = Map.copyOf(fields);
        this.fields = fields;
        Components.nonNull(this);
    }

    public static Result<MemInfo> memInfo(String text) {
        return HostText.table(WHAT, text, MemInfo::pair).map(MemInfo::new);
    }

    /// The named byte figure.
    public Result<Long> field(String key) {
        return HostText.field(WHAT, fields, key).flatMap(reading -> reading.bytes(key));
    }

    private static Result<Entry<String, Reading>> pair(String line) {
        var parts = line.trim().split("\\s+");

        return switch (parts.length) {
            case 2 -> entry(parts[0], parts[1], false);
            case 3 -> parts[2].equals("kB")
                      ? entry(parts[0], parts[1], true)
                      : HostError.Malformed.malformed(WHAT, "unknown unit: " + line).result();
            default -> HostError.Malformed.malformed(WHAT, "not a key and a value: " + line).result();
        };
    }

    private static Result<Entry<String, Reading>> entry(String key, String count, boolean sized) {
        return key.endsWith(":")
               ? HostText.number(WHAT, count).flatMap(value -> row(key, value, sized))
               : HostError.Malformed.malformed(WHAT, "key without a colon: " + key).result();
    }

    private static Result<Entry<String, Reading>> row(String key, long value, boolean sized) {
        return reading(key, value, sized).map(reading -> named(key, reading));
    }

    private static Entry<String, Reading> named(String key, Reading reading) {
        return Map.entry(key.substring(0, key.length() - 1),
                         reading);
    }

    /// A `kB` figure is checked to fit as bytes before it is multiplied, which is what `Math.multiplyExact` decides, without
    /// the exception (a `lift` outside the adapter zone is refused by JBCT-ARCH-02): within `[MIN/1024, MAX/1024]` the product
    /// is exact.
    private static Result<Reading> reading(String key, long value, boolean sized) {
        return sized
               ? Verify.ensure(value,
                               Verify.Is::between,
                               Long.MIN_VALUE / KILOBYTE,
                               Long.MAX_VALUE / KILOBYTE,
                               HostError.Malformed.malformed(WHAT, key + " " + value + " kB does not fit as bytes"))
                       .map(kilobytes -> Reading.reading(kilobytes * KILOBYTE, true))
               : success(Reading.reading(value, false));
    }
}
