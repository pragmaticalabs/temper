package org.pragmatica.temper.v2.agent.seam;

import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.Grammar.Unit;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Result.success;


/// A host text file read against its `Grammar`: every figure by key, each with the unit its column carried. A figure is asked
/// for in its own unit: a count is not read as bytes, nor bytes as a count.
public record HostTable(String what, Map<String, Figure> figures) {
    /// One figure: `value` in bytes when the column was `kB`, as written otherwise.
    public record Figure(long value, Unit unit) {
        public Figure(long value, Unit unit) {
            this.value = value;
            this.unit = unit;
            Components.nonNull(this);
        }

        public static Figure figure(long value, Unit unit) {
            return new Figure(value, unit);
        }

        Result<Long> in(Unit wanted, String what, String key) {
            return unit == wanted
                   ? success(value)
                   : HostError.Malformed.malformed(what, key + " is " + unit + ", not " + wanted).result();
        }
    }

    public HostTable(String what, Map<String, Figure> figures) {
        this.what = what;
        this.figures = Map.copyOf(figures);
        Components.nonNull(this);
    }

    public static HostTable hostTable(String what, Map<String, Figure> figures) {
        return new HostTable(what, figures);
    }

    /// The figure of a key written without a unit (`HugePages_Total`, a `memory.stat` field).
    public Result<Long> plain(String key) {
        return figure(key, Unit.NONE);
    }

    /// The figure of a key written in `kB`, in bytes.
    public Result<Long> bytes(String key) {
        return figure(key, Unit.KILOBYTES);
    }

    /// The figures of a key declared variadic: 0..n of them.
    public Result<List<Long>> tokens(String key) {
        return HostError.Unreadable.unreadable(what, "tokens of " + key + " are not read yet").result();
    }

    /// The one figure of a one-number file.
    public Result<Long> number() {
        return plain(what);
    }

    private Result<Long> figure(String key, Unit unit) {
        return HostText.field(what, figures, key).flatMap(figure -> figure.in(unit, what, key));
    }
}
