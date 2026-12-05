package org.pragmatica.temper.v2.agent.seam;

import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.Grammar.Unit;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Result.success;


/// A host text file read against its `Grammar`: the figure of every key the grammar names, each with the unit its column carried,
/// and the figures of every variadic key. A key the grammar does not name is not in the table: its value was never read, and no
/// accessor asks for it (C-S2-PARSE-2). A figure is asked for in its own unit: a count is not read as bytes, nor bytes as a count.
/// A file of one line of text holds that text under its `what` (`text`), a record holds the words of its named fields
/// (`word`) beside its figures, and a line of words holds them as its names (`list`) (C-S2-PARSE-4, C-S2-PARSE-5).
public record HostTable(String what,
                        Map<String, Figure> figures,
                        Map<String, List<Figure>> lists,
                        Map<String, String> words,
                        Map<String, List<String>> names) {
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

    public HostTable(String what,
                     Map<String, Figure> figures,
                     Map<String, List<Figure>> lists,
                     Map<String, String> words,
                     Map<String, List<String>> names) {
        this.what = what;
        this.figures = Map.copyOf(figures);
        this.lists = Map.copyOf(lists);
        this.words = Map.copyOf(words);
        this.names = Map.copyOf(names);
        Components.nonNull(this);
    }

    public static HostTable hostTable(String what,
                                      Map<String, Figure> figures,
                                      Map<String, List<Figure>> lists,
                                      Map<String, String> words,
                                      Map<String, List<String>> names) {
        return new HostTable(what, figures, lists, words, names);
    }

    public static HostTable hostTable(String what, Map<String, Figure> figures, Map<String, List<Figure>> lists) {
        return hostTable(what, figures, lists, Map.of(), Map.of());
    }

    /// A table of one line of text.
    public static HostTable hostTable(String what, String text) {
        return hostTable(what, Map.of(), Map.of(), Map.of(what, text), Map.of());
    }

    /// A table of fixed figures only.
    public static HostTable hostTable(String what, Map<String, Figure> figures) {
        return hostTable(what, figures, Map.of());
    }

    /// The figure of a key written without a unit (`HugePages_Total`, a `memory.stat` field).
    public Result<Long> plain(String key) {
        return figure(key, Unit.NONE);
    }

    /// The figure of a key written in `kB`, in bytes.
    public Result<Long> bytes(String key) {
        return figure(key, Unit.KILOBYTES);
    }

    /// The figures of a key declared variadic: 0..n of them, in the order of the line.
    public Result<List<Long>> tokens(String key) {
        return HostText.field(what, lists, key).map(HostTable::values);
    }

    private static List<Long> values(List<Figure> figures) {
        return figures.stream()
                      .map(Figure::value)
                      .toList();
    }

    /// The text of a file of one line of text: its path, after the lead.
    public Result<String> text() {
        return word(what);
    }

    /// The word of a named field of a record.
    public Result<String> word(String key) {
        return HostText.field(what, words, key);
    }

    /// The names held under `key`: the words of a line of words are held under its `what`.
    public Result<List<String>> names(String key) {
        return HostText.field(what, names, key);
    }

    /// The words of a file of one line of words: its names, under its `what`.
    public Result<List<String>> list() {
        return names(what);
    }

    /// The one figure of a one-number file.
    public Result<Long> number() {
        return plain(what);
    }

    private Result<Long> figure(String key, Unit unit) {
        return HostText.field(what, figures, key).flatMap(figure -> figure.in(unit, what, key));
    }
}
