package org.pragmatica.temper.v2.agent.seam;

import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.agent.seam.Grammar.Shape;
import org.pragmatica.temper.v2.agent.seam.Grammar.Unit;
import org.pragmatica.temper.v2.agent.seam.HostTable.Figure;

import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The text the kernel writes under `/proc` and `/sys`, read into numbers by one parser (C-S2-PARSE): `table` reads EVERY line
/// of a file against the file's `Grammar`, and `read` and `find` are the only ways a host file's text enters the agent. A
/// line the grammar does not fit, an unknown unit, a repeated key or a read cut short is a failure, never a zero or a smaller
/// number; `number` reads one token of text that is not a file (a command's output). `HostReadGateTest` refuses any other
/// parsing of host text in the agent's main code.
public sealed interface HostText {
    /// The file of a table entry that has no cgroup in it, read against the entry's grammar.
    static Result<HostTable> read(HostFiles files, HostPath file) {
        return files.read(file.path())
                    .flatMap(text -> table(file.grammar(),
                                           text));
    }

    /// The file of a per-cgroup table entry, for the named cgroup, read against the entry's grammar.
    static Result<HostTable> read(HostFiles files, HostPath file, String cgroup) {
        return files.read(file.in(cgroup))
                    .flatMap(text -> table(file.grammar(),
                                           text));
    }

    /// Like `read`, for a file whose absence is an answer (`none`, the three-way read of `HostFiles.find`); a file that is
    /// there is read against its grammar, and a text that does not fit it is a failure.
    static Result<Option<HostTable>> find(HostFiles files, HostPath file) {
        return files.find(file.path())
                    .flatMap(found -> parsed(file, found));
    }

    private static Result<Option<HostTable>> parsed(HostPath file, Option<String> found) {
        return found.fold(() -> success(Option.<HostTable> none()), text -> someTable(file, text));
    }

    private static Result<Option<HostTable>> someTable(HostPath file, String text) {
        return table(file.grammar(), text).map(table -> some(table));
    }

    /// The text read against the grammar: a text that ends inside a line is unreadable, then the header, then every line, then
    /// the required keys.
    static Result<HostTable> table(Grammar grammar, String text) {
        return complete(grammar.what(),
                        text).flatMap(whole -> body(grammar, whole))
                       .flatMap(lines -> figures(grammar, lines))
                       .flatMap(figures -> present(grammar, figures))
                       .map(figures -> HostTable.hostTable(grammar.what(),
                                                           figures));
    }

    /// A decimal number: one token of text that is not a host file.
    static Result<Long> number(String what, String text) {
        return Number.parseLong(text.trim()).mapError(cause -> HostError.Malformed.malformed(what, cause.message()));
    }

    /// The named figure of a table. A table that lacks it was read short: unreadable, never a zero.
    static <V> Result<V> field(String what, Map<String, V> table, String key) {
        return option(table.get(key)).toResult(HostError.Unreadable.unreadable(what,
                                                                               "no field " + key
                                                                              + ", the read is cut short"));
    }

    /// The text, when it is empty or ends at a line end. The kernel ends every line of these files with a line end, so a text
    /// that does not was cut short (possibly inside a number, which would read as a smaller one).
    static Result<String> complete(String what, String text) {
        return text.isEmpty() || text.endsWith("\n")
               ? success(text)
               : HostError.Unreadable.unreadable(what, "the last line is cut short").result();
    }

    private static Result<List<String>> body(Grammar grammar, String text) {
        var skip = grammar.header().size();
        var lines = text.lines().toList();

        return lines.size() < skip
               ? HostError.Unreadable.unreadable(grammar.what(),
                                                 "the header is cut short")
                                     .result()
               : headers(grammar, lines.subList(0, skip)).map(_ -> lines.subList(skip, lines.size()));
    }

    private static Result<List<String>> headers(Grammar grammar, List<String> lines) {
        return inOrder(IntStream.range(0,
                                       lines.size())
                                .mapToObj(index -> header(grammar,
                                                          index,
                                                          lines.get(index)))
                                .toList());
    }

    private static Result<String> header(Grammar grammar, int index, String line) {
        return headerFits(grammar.header().get(index),
                          columns(line))
               ? success(line)
               : HostError.Malformed.malformed(grammar.what(),
                                               "header line " + (index + 1)
                                              + " is not " + grammar.header()
                                                                    .get(index)
                                              + ": " + line)
                                    .result();
    }

    /// The same columns as the header's, each equal to its header column unless that is empty (any text).
    private static boolean headerFits(List<String> expected, List<String> columns) {
        return expected.size() == columns.size() && IntStream.range(0,
                                                                    expected.size())
                                                             .allMatch(index -> expected.get(index)
                                                                                        .isEmpty() || expected.get(index)
                                                                                                              .equals(columns.get(index)));
    }

    /// The results of every line in file order, or the first one that failed: the cause names the first bad line.
    private static <T> Result<List<T>> inOrder(List<Result<T>> results) {
        return Option.from(results.stream().filter(Result::isFailure).findFirst()).fold(() -> Result.allOf(results),
                                                                                        failed -> failed.map(HostText::single));
    }

    private static <T> List<T> single(T value) {
        return List.of(value);
    }

    private static Result<Map<String, Figure>> figures(Grammar grammar, List<String> lines) {
        return inOrder(lines.stream().map(line -> entry(grammar, line)).toList()).flatMap(entries -> unique(grammar,
                                                                                                            entries));
    }

    private static Result<Entry<String, Figure>> entry(Grammar grammar, String line) {
        var columns = columns(line);
        var key = keyOf(grammar, columns);

        return shapeOf(grammar, key, columns, line).flatMap(shape -> named(grammar, key, columns, shape));
    }

    private static Result<Entry<String, Figure>> named(Grammar grammar,
                                                       Option<String> key,
                                                       List<String> columns,
                                                       Shape shape) {
        var name = shape.keyed()
                   ? key.or("")
                   : grammar.what();

        return figure(grammar.what(),
                      name,
                      shape,
                      columns.get(shape.value())).map(figure -> Map.entry(name, figure));
    }

    private static Result<Figure> figure(String what, String name, Shape shape, String token) {
        return number(what, token).flatMap(value -> scaled(what,
                                                           name,
                                                           shape.unit(),
                                                           value))
                     .map(value -> Figure.figure(value,
                                                 shape.unit()));
    }

    /// A figure of a unit is checked to fit as bytes before it is multiplied, which is what `Math.multiplyExact` decides,
    /// without the exception (a `lift` outside the adapter zone is refused by JBCT-ARCH-02): within
    /// `[MIN/factor, MAX/factor]` the product is exact.
    private static Result<Long> scaled(String what, String name, Unit unit, long value) {
        return Verify.ensure(value,
                             Verify.Is::between,
                             Long.MIN_VALUE / unit.factor(),
                             Long.MAX_VALUE / unit.factor(),
                             HostError.Malformed.malformed(what,
                                                           name
                                                          + " " + value
                                                          + " " + unit.token()
                                                          + " does not fit as bytes"))
                     .map(figure -> figure * unit.factor());
    }

    /// The first column less the grammar's suffix, when the line opens with it.
    private static Option<String> keyOf(Grammar grammar, List<String> columns) {
        return Option.from(columns.stream().findFirst())
                     .filter(first -> first.endsWith(grammar.suffix()))
                     .map(first -> first.substring(0,
                                                   first.length() - grammar.suffix().length()));
    }

    /// A named key has its own shape and no other; an unnamed key takes the first of the grammar's others that fits.
    private static Result<Shape> shapeOf(Grammar grammar, Option<String> key, List<String> columns, String line) {
        return Option.from(candidates(grammar, key).stream().filter(shape -> fits(shape, key, columns)).findFirst()).toResult(HostError.Malformed.malformed(grammar.what(),
                                                                                                                                                            "not a line of this file: " + line));
    }

    private static List<Shape> candidates(Grammar grammar, Option<String> key) {
        return key.flatMap(name -> option(grammar.keys().get(name)))
                  .fold(() -> grammar.others(),
                        List::of);
    }

    /// The columns are exactly the shape's: its count, the key where it has one, the unit where it has one.
    private static boolean fits(Shape shape, Option<String> key, List<String> columns) {
        return columns.size() == shape.arity()
               && (key.isPresent() || !shape.keyed())
               && unitFits(shape, columns);
    }

    private static boolean unitFits(Shape shape, List<String> columns) {
        return shape.unit() == Unit.NONE || columns.getLast()
                                                   .equals(shape.unit().token());
    }

    /// The kernel repeats no key of these files: a repeated one is not a table this grammar reads.
    private static Result<Map<String, Figure>> unique(Grammar grammar, List<Entry<String, Figure>> entries) {
        var figures = entries.stream()
                             .collect(Collectors.toMap(Entry::getKey,
                                                       Entry::getValue,
                                                       (first, second) -> second));

        return figures.size() == entries.size()
               ? success(figures)
               : HostError.Malformed.malformed(grammar.what(),
                                               "a key is repeated")
                                    .result();
    }

    private static Result<Map<String, Figure>> present(Grammar grammar, Map<String, Figure> figures) {
        return Option.from(grammar.required().stream().filter(key -> !figures.containsKey(key)).findFirst()).fold(() -> success(figures),
                                                                                                                  key -> HostError.Unreadable.unreadable(grammar.what(),
                                                                                                                                                         "no field " + key
                                                                                                                                                        + ", the read is cut short")
                                                                                                                                             .result());
    }

    private static List<String> columns(String line) {
        return line.isBlank()
               ? List.of()
               : List.of(line.split("\\s+"));
    }

    record unused() implements HostText {}
}
