package org.pragmatica.temper.v2.agent.seam;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.stream.Collectors;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.agent.seam.Grammar.Field;
import org.pragmatica.temper.v2.agent.seam.Grammar.Form;
import org.pragmatica.temper.v2.agent.seam.Grammar.Shape;
import org.pragmatica.temper.v2.agent.seam.Grammar.Unit;
import org.pragmatica.temper.v2.agent.seam.HostTable.Figure;
import org.pragmatica.temper.v2.agent.seam.Reading.Kind;

import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The text the kernel writes under `/proc` and `/sys`, read into numbers by one parser (C-S2-PARSE): `table` reads EVERY line
/// of a file against the file's `Grammar`, and `read` and `find` are the only ways a host file's text enters the agent. A
/// line the grammar does not fit, an unknown unit, a repeated key or a read cut short is a failure, never a zero or a smaller
/// number; a key the grammar does not name is checked against the generic line form and its value is never read (the one rule
/// of `Grammar`); a file of one line of text and a command's one record are read by the same parser against the grammar's form
/// (C-S2-PARSE-4, C-S2-PARSE-5); `number` reads one token of text that is not a file (a command's output). `HostReadGateTest` refuses any other
/// parsing of host text in the agent's main code.
public sealed interface HostText {
    /// A commit named on a line of git's refusal: the full id, then a space or the line's end.
    Pattern NAMED_COMMIT = Pattern.compile("(?m)^error: ([0-9a-f]{40})(?= |$)");

    /// The file of a table entry that has no cgroup in it, read against the entry's grammar.
    static Result<HostTable> read(HostFiles files, HostPath file) {
        return files.read(file.path())
                    .flatMap(text -> table(file.grammar(),
                                           text));
    }

    /// The file of a per-cgroup table entry, for the named cgroup, read against the entry's grammar.
    static Result<HostTable> read(HostFiles files, HostPath file, String cgroup) {
        return file.in(cgroup)
                   .flatMap(files::read)
                   .flatMap(text -> table(file.grammar(),
                                          text));
    }

    /// The file of a per-process table entry, for the pid (`/proc/<pid>/status`), read against the entry's grammar.
    static Result<HostTable> read(HostFiles files, HostPath file, long pid) {
        return files.read(file.of(pid))
                    .flatMap(text -> table(file.grammar(),
                                           text));
    }

    /// Like `read`, for a file whose absence is an answer (`none`, the three-way read of `HostFiles.find`); a file that is
    /// there is read against its grammar, and a text that does not fit it is a failure.
    static Result<Option<HostTable>> find(HostFiles files, HostPath file) {
        return files.find(file.path())
                    .flatMap(found -> parsed(file, found));
    }

    /// Like `find`, for a per-cgroup table entry, for the named cgroup.
    static Result<Option<HostTable>> find(HostFiles files, HostPath file, String cgroup) {
        return file.in(cgroup)
                   .flatMap(files::find)
                   .flatMap(found -> parsed(file, found));
    }

    /// Like `find`, for the copy a unit left of a host file (#470: its own `memory.peak` and `memory.stat`), at the host path `copy`, read against the grammar of the entry it was copied from; a copy that is not there is `none`.
    public static Result<Option<HostTable>> findCaptured(HostFiles files, HostPath copiedFrom, String copy) {
        return files.find(copy)
                    .flatMap(found -> parsed(copiedFrom, found));
    }

    private static Result<Option<HostTable>> parsed(HostPath file, Option<String> found) {
        return found.fold(() -> success(Option.<HostTable> none()), text -> someTable(file, text));
    }

    private static Result<Option<HostTable>> someTable(HostPath file, String text) {
        return table(file.grammar(), text).map(table -> some(table));
    }

    /// Like `find`, for a file the agent wrote itself (auto-sizing S1: the sampler's `own-pinned.max`), at the host path `path`, read against the grammar `grammar`; a file that is not there is `none`.
    public static Result<Option<HostTable>> findWritten(HostFiles files, Grammar grammar, String path) {
        return files.find(path)
                    .flatMap(found -> found.fold(() -> success(Option.<HostTable> none()),
                                                 text -> table(grammar, text).map(table -> some(table))));
    }

    /// The part of a unit's name between `prefix` and `suffix` (`temper-job-<id>.service` gives `<id>`); `none` for a name that does not start and end so, or that has nothing between them.
    public static Option<String> between(String name, String prefix, String suffix) {
        return name.startsWith(prefix) && name.endsWith(suffix) && name.length() > prefix.length() + suffix.length()
               ? some(name.substring(prefix.length(),
                                     name.length() - suffix.length()))
               : Option.none();
    }

    /// The text of a file a unit copied from a host file (#354: its own `memory.events`, copied before systemd removed the cgroup), read against the grammar of the entry it was copied from: the same parser, the same refusals.
    public static Result<HostTable> captured(HostPath copiedFrom, String text) {
        return table(copiedFrom.grammar(), text);
    }

    /// The text read against the grammar, by the grammar's form: lines (a text that ends inside a line is unreadable, then the header,
    /// then every line, then the required keys; the table holds the figures of the keys the grammar names and nothing of any other
    /// key), one line of text, one record, one line of words, or an opening line.
    static Result<HostTable> table(Grammar grammar, String text) {
        return switch (grammar.form()) {
            case Form.Lines _ -> lines(grammar, text);
            case Form.Text form -> oneText(grammar, form, text);
            case Form.Records form -> oneRecord(grammar, form, text);
            case Form.Opening form -> opened(grammar, form, text);
            case Form.Words _ -> oneWords(grammar, text);
            case Form.Mounts _ -> mounts(grammar, text);
            case Form.Definition _ -> definition(grammar, text);
            case Form.Figures form -> figures(grammar, form, text);
        };
    }

    /// Bare figures, one to a line: exactly as many lines as the form has names, each a non-negative number held under its name.
    private static Result<HostTable> figures(Grammar grammar, Form.Figures form, String text) {
        return complete(grammar.what(),
                        text).map(whole -> whole.lines()
                                                .toList())
                       .flatMap(lines -> figuresOf(grammar, form, lines));
    }

    private static Result<HostTable> figuresOf(Grammar grammar, Form.Figures form, List<String> lines) {
        return lines.size() == form.names()
                                   .size()
               ? inOrder(IntStream.range(0,
                                         lines.size())
                                  .mapToObj(index -> numberCell(grammar.what(),
                                                                form.names().get(index),
                                                                lines.get(index)))
                                  .toList()).map(HostText::kept)
                        .map(figures -> HostTable.hostTable(grammar.what(),
                                                            figures))
               : HostError.Malformed.malformed(grammar.what(),
                                               "not " + form.names().size() + " lines: " + lines.size() + " lines")
                                    .result();
    }

    /// A definition: every line that is not blank, not a `#` comment and has a word after its key, read as the key and its words; the first line of a key holds it.
    private static Result<HostTable> definition(Grammar grammar, String text) {
        var rows = text.lines()
                       .map(String::strip)
                       .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                       .map(HostText::columns)
                       .filter(columns -> columns.size() >= 2)
                       .collect(Collectors.toMap(columns -> columns.getFirst(),
                                                 columns -> columns.subList(1,
                                                                            columns.size()),
                                                 (first, _) -> first));

        return success(HostTable.hostTable(grammar.what(), Map.of(), Map.of(), Map.of(), rows));
    }

    /// The names a command's file lists, one per line, as one line of single spaces: the list of `toolchain-missing`, which the unit wrote.
    public static String squeezed(String text) {
        return text.strip()
                   .replaceAll("\\s+", " ");
    }

    /// A text of mounts: complete lines, one or more, each one mount (`id parent major:minor root point options [optional fields] - type
    /// source super-options`). The table holds, under each filesystem type, the super-options of every mount of that type, in the order
    /// of the lines; the mount options column is the mount's own and is never read.
    private static Result<HostTable> mounts(Grammar grammar, String text) {
        return complete(grammar.what(),
                        text).flatMap(whole -> inOrder(whole.lines().map(line -> mount(grammar, line)).toList()))
                       .flatMap(found -> mountsPresent(grammar, found))
                       .map(found -> mountTable(grammar, found));
    }

    private static Result<List<Mount>> mountsPresent(Grammar grammar, List<Mount> found) {
        return found.isEmpty()
               ? HostError.Malformed.malformed(grammar.what(),
                                               "no mount")
                                    .result()
               : success(found);
    }

    private static HostTable mountTable(Grammar grammar, List<Mount> found) {
        return HostTable.hostTable(grammar.what(),
                                   Map.of(),
                                   Map.of(),
                                   Map.of(),
                                   found.stream()
                                        .collect(Collectors.groupingBy(Mount::type,
                                                                       Collectors.flatMapping(mount -> mount.options()
                                                                                                            .stream(),
                                                                                              Collectors.toList()))));
    }

    private static Result<Mount> mount(Grammar grammar, String line) {
        var columns = columns(line);
        var separator = mountSeparator(columns);

        return fitsMount(columns, separator)
               ? success(Mount.mount(columns.get(separator + 1),
                                     List.of(columns.get(separator + 3).split(",", -1))))
               : HostError.Malformed.malformed(grammar.what(),
                                               "not a mount: " + line)
                                    .result();
    }

    /// The column of the `-` that ends a mount's optional fields (after id, parent, major:minor, root, point and options), or `-1`.
    private static int mountSeparator(List<String> columns) {
        return IntStream.range(6,
                               columns.size())
                        .filter(index -> columns.get(index)
                                                .equals("-"))
                        .findFirst()
                        .orElse(-1);
    }

    /// A mount fits when the separator is there, exactly the type, the source and the super-options follow it, the id and the parent
    /// are numbers and the device is `major:minor`.
    private static boolean fitsMount(List<String> columns, int separator) {
        return separator >= 6
               && columns.size() == separator + 4
               && isNumber(columns.get(0))
               && isNumber(columns.get(1))
               && isDevice(columns.get(2));
    }

    private static boolean isDevice(String column) {
        var parts = column.split(":", -1);

        return parts.length == 2
               && isNumber(parts[0])
               && isNumber(parts[1]);
    }

    private static boolean isNumber(String column) {
        return ! column.isEmpty()
               && column.chars()
                        .allMatch(code -> code >= '0' && code <= '9');
    }

    private static Result<HostTable> lines(Grammar grammar, String text) {
        return complete(grammar.what(),
                        text).flatMap(whole -> body(grammar, whole))
                       .flatMap(lines -> readings(grammar, lines))
                       .flatMap(readings -> present(grammar, readings))
                       .map(readings -> assembled(grammar, readings));
    }

    /// The one line of a text that is a line and no more: a text that ends inside it, holds none (a blank line is none), or holds a
    /// second is unreadable.
    private static Result<String> theOnlyLine(Grammar grammar, String text) {
        return complete(grammar.what(),
                        text).map(whole -> whole.lines()
                                                .toList())
                       .flatMap(lines -> exactlyOne(grammar, lines));
    }

    private static Result<String> exactlyOne(Grammar grammar, List<String> lines) {
        return lines.size() == 1 && !lines.getFirst()
                                          .isBlank()
               ? success(lines.getFirst())
               : HostError.Malformed.malformed(grammar.what(),
                                               "not exactly one line: " + lines.size() + " lines")
                                    .result();
    }

    /// One line of the lead and an absolute path: the table holds the path.
    private static Result<HostTable> oneText(Grammar grammar, Form.Text form, String text) {
        return theOnlyLine(grammar, text).flatMap(line -> path(grammar, form, line))
                          .map(path -> HostTable.hostTable(grammar.what(),
                                                           path));
    }

    private static Result<String> path(Grammar grammar, Form.Text form, String line) {
        return line.startsWith(form.lead()) && line.startsWith("/",
                                                               form.lead().length())
               ? success(line.substring(form.lead().length()))
               : HostError.Malformed.malformed(grammar.what(),
                                               "not " + form.lead() + " and an absolute path: " + line)
                                    .result();
    }

    /// A text whose first line is the form's line: the table holds that line, and as its list the commits the lines after it name.
    private static Result<HostTable> opened(Grammar grammar, Form.Opening form, String text) {
        return Option.from(text.lines().findFirst())
                     .filter(form.line()::equals)
                     .toResult(HostError.Malformed.malformed(grammar.what(),
                                                             "does not open with " + form.line()))
                     .map(line -> HostTable.hostTable(grammar.what(),
                                                      Map.of(),
                                                      Map.of(),
                                                      Map.of(grammar.what(),
                                                             line),
                                                      Map.of(grammar.what(),
                                                             commitsNamed(text))));
    }

    /// The commits of the lines `error: <id> <subject>`, in their order; any other line names none.
    private static List<String> commitsNamed(String text) {
        return NAMED_COMMIT.matcher(text)
                           .results()
                           .map(found -> found.group(1))
                           .toList();
    }

    /// One line of words at single spaces: the table holds them as the names under the grammar's `what`.
    private static Result<HostTable> oneWords(Grammar grammar, String text) {
        return theOnlyLine(grammar, text).map(line -> List.of(line.split(" ", -1)))
                          .flatMap(words -> unempty(grammar, words))
                          .map(words -> HostTable.hostTable(grammar.what(),
                                                            Map.of(),
                                                            Map.of(),
                                                            Map.of(),
                                                            Map.of(grammar.what(),
                                                                   words)));
    }

    private static Result<List<String>> unempty(Grammar grammar, List<String> words) {
        return words.stream()
                    .noneMatch(String::isEmpty)
               ? success(words)
               : HostError.Malformed.malformed(grammar.what(),
                                               "a word of the line is empty")
                                    .result();
    }

    /// One record: its fields at the separator, as many as the grammar declares, each of its kind.
    private static Result<HostTable> oneRecord(Grammar grammar, Form.Records form, String text) {
        return theOnlyLine(grammar, text).map(line -> List.of(line.split(Pattern.quote(form.separator()),
                                                                         - 1)))
                          .flatMap(fields -> withCount(grammar, form, fields))
                          .flatMap(fields -> recorded(grammar, form, fields));
    }

    private static Result<List<String>> withCount(Grammar grammar, Form.Records form, List<String> fields) {
        return fields.size() == form.fields()
                                    .size()
               ? success(fields)
               : HostError.Malformed.malformed(grammar.what(),
                                               "not a record of " + form.fields()
                                                                        .size()
                                              + " fields: " + fields.size()
                                              + " fields")
                                    .result();
    }

    private static Result<HostTable> recorded(Grammar grammar, Form.Records form, List<String> fields) {
        return numbered(grammar, form, fields).map(figures -> HostTable.hostTable(grammar.what(),
                                                                                  figures,
                                                                                  Map.of(),
                                                                                  words(form, fields),
                                                                                  Map.of()));
    }

    /// The figures of the NUMBER fields: every one is checked as a number, and the ones with a name are kept.
    private static Result<Map<String, Figure>> numbered(Grammar grammar, Form.Records form, List<String> fields) {
        return inOrder(IntStream.range(0,
                                       fields.size())
                                .filter(index -> kindOf(form, index) == Field.Kind.NUMBER)
                                .mapToObj(index -> numberCell(grammar.what(),
                                                              form.fields().get(index).name(),
                                                              fields.get(index)))
                                .toList()).map(HostText::kept);
    }

    private static Result<Map.Entry<String, Figure>> numberCell(String what, String name, String field) {
        return figure(what, name, Shape.NUMBER, field).map(figure -> Map.entry(name, figure));
    }

    private static <V> Map<String, V> kept(List<Map.Entry<String, V>> entries) {
        return entries.stream()
                      .filter(HostText::named)
                      .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static boolean named(Map.Entry<String, ?> entry) {
        return ! entry.getKey()
                      .isEmpty();
    }

    private static Map<String, String> words(Form.Records form, List<String> fields) {
        return IntStream.range(0,
                               fields.size())
                        .filter(index -> kindOf(form, index) == Field.Kind.WORD && !form.fields()
                                                                                        .get(index)
                                                                                        .name()
                                                                                        .isEmpty())
                        .boxed()
                        .collect(Collectors.toMap(index -> form.fields()
                                                               .get(index)
                                                               .name(),
                                                  fields::get));
    }

    private static Field.Kind kindOf(Form.Records form, int index) {
        return form.fields()
                   .get(index)
                   .kind();
    }

    /// What follows the lead in a name the host listed (`<step>.<ticket>` -> `<ticket>`), `none` when the name does not begin with the lead
    /// or nothing follows it: a name read from a listing is host text, taken apart here with the other host text (C-S2-PARSE).
    public static Option<String> after(String lead, String name) {
        return name.startsWith(lead) && name.length() > lead.length()
               ? some(name.substring(lead.length()))
               : Option.none();
    }

    /// The last line of what a command wrote: git says there why it failed, after its progress and its hints.
    public static String lastLine(String text) {
        var written = text.strip();

        return written.substring(written.lastIndexOf('\n') + 1);
    }

    /// What follows the first line that is exactly `line`, `none` when no line of `text` is it: how a command's own marker is taken apart from what the command then wrote.
    public static Option<String> afterLine(String line, String text) {
        var at = ("\n" + text).indexOf("\n" + line + "\n");

        return at < 0
               ? Option.none()
               : some(text.substring(at + line.length() + 1));
    }

    /// [#number] for a caller outside this package: a byte count of the agent's own configuration.
    public static Result<Long> count(String what, String text) {
        return number(what, text);
    }

    /// A decimal number that is not negative: one token of text that is not a host file, and the only parse of a figure of
    /// any host file (`figure` goes through it). Every figure of the agent is a byte count or an event count, which no kernel
    /// prints below zero; a negative one is unreadable, never a smaller bound (a negative `memory.current` raises `H`).
    static Result<Long> number(String what, String text) {
        return signed(what, text).flatMap(value -> nonNegative(what, value));
    }

    /// A decimal number of either sign, for the output of a command whose property is signed (`OOMScoreAdjust` is -950): not a
    /// figure of a host file, so the byte-count rule of `number` does not apply to it.
    static Result<Long> signed(String what, String text) {
        return Number.parseLong(text.trim()).mapError(cause -> HostError.Malformed.malformed(what, cause.message()));
    }

    /// The cgroup that holds the one `systemctl` names as a unit's `ControlGroup` (`/a/b/c` -> `/a/b`): text of a command, taken
    /// apart here with the other host text. Trailing slashes are not part of the name (`/a/b/` is `/a/b`). Never the unit's own
    /// group: a value with no parent (empty, `/`, `/c`, `c`) is refused, and so is a unit directly under `temper.slice`, whose
    /// holder would be the queue's slice with every job unit in it, the job's own among them.
    static Result<String> holdingGroup(String controlGroup) {
        var name = withoutTrailingSlashes(controlGroup);
        var slash = name.lastIndexOf('/');

        return slash <= 0
               ? noHolder(controlGroup, "it has no parent cgroup")
               : directlyUnderQueue(name.substring(0, slash))
                 ? noHolder(controlGroup, "its parent is the queue's own temper.slice")
                 : Result.success(name.substring(0, slash));
    }

    /// The cgroup paths from the first name down to `path` itself, one per level (`/a/b/c` gives `/a`, `/a/b`, `/a/b/c`): where a window reads the siblings of the path to a unit.
    static List<String> levels(String path) {
        var parts = withoutTrailingSlashes(path).substring(1).split("/");

        return IntStream.rangeClosed(1, parts.length)
                        .mapToObj(count -> "/" + String.join("/",
                                                             Arrays.copyOfRange(parts, 0, count)))
                        .toList();
    }

    /// The last name of a cgroup path (`/a/b/c` -> `c`, `c` -> `c`): the name the cgroup itself carries, where a window tells a job unit or the queue's slice from any other.
    static String lastName(String path) {
        var name = withoutTrailingSlashes(path);

        return name.substring(name.lastIndexOf('/') + 1);
    }

    /// The name of a cgroup from the path `/proc/<pid>/cgroup` gives (`/a/b/c` -> `a/b/c`, the spelling of `HostPath.in`): trailing slashes are not
    /// part of it, and a path with no name (`/`) is refused. A path that is not absolute is refused by the grammar that read it.
    static Result<String> cgroupName(String path) {
        var name = withoutTrailingSlashes(path);

        return name.length() > 1 && name.charAt(0) == '/'
               ? Result.success(name.substring(1))
               : noHolder(path, "it names no cgroup");
    }

    /// The cgroup that holds the cgroup named `name` (`a/b/c` -> `a/b`); a name with no parent (`c`) is refused. Unlike `holdingGroup` the queue's own
    /// `temper.slice` is a holder: it is where a unit placed directly in the queue's slice lives.
    static Result<String> parentName(String name) {
        var slash = name.lastIndexOf('/');

        return slash <= 0
               ? noHolder(name, "it has no parent cgroup")
               : Result.success(name.substring(0, slash));
    }

    private static boolean directlyUnderQueue(String parent) {
        return parent.endsWith("/temper.slice");
    }

    private static String withoutTrailingSlashes(String text) {
        var end = text.length();

        while (end > 0 && text.charAt(end - 1) == '/') {
            end--;
        }

        return text.substring(0, end);
    }

    private static Result<String> noHolder(String controlGroup, String reason) {
        return HostError.Unreadable.unreadable("ControlGroup '" + controlGroup + "'", reason).result();
    }

    private static Result<Long> nonNegative(String what, long value) {
        return Verify.ensure(value,
                             Verify.Is::nonNegative,
                             HostError.Unreadable.unreadable(what, "the figure " + value + " is negative"));
    }

    /// The kernel log (`journalctl -k -o cat`) read for the global kill line, `Out of memory: Killed process <pid> (<comm>) ...`.
    /// A line is that line when it opens with the five columns `Out of memory: Killed process`, wherever else the phrase sits; it
    /// then must carry a number and a `(`-led command name, or the log is unreadable (a kernel that rewords the line alarms,
    /// never reads as "no kill line"). A text that ends inside a line is unreadable.
    static Result<Boolean> globalKill(String what, String text) {
        return complete(what, text).flatMap(whole -> killLines(what,
                                                               whole.lines().toList()));
    }

    private static Result<Boolean> killLines(String what, List<String> lines) {
        return Result.allOf(lines.stream().map(line -> killLine(what, line)).toList()).map(found -> found.contains(true));
    }

    private static Result<Boolean> killLine(String what, String line) {
        var columns = columns(line);

        return opensKill(columns)
               ? killShape(what, line, columns)
               : success(false);
    }

    private static boolean opensKill(List<String> columns) {
        return columns.size() >= killOpening().size() && columns.subList(0,
                                                                         killOpening().size())
                                                                .equals(killOpening());
    }

    private static List<String> killOpening() {
        return List.of("Out", "of", "memory:", "Killed", "process");
    }

    private static Result<Boolean> killShape(String what, String line, List<String> columns) {
        return columns.size() >= 7 && columns.get(6)
                                             .startsWith("(")
               ? number(what, columns.get(5)).map(_ -> true)
               : HostError.Malformed.malformed(what, "not a kill line, `Killed process <pid> (<comm>)`: " + line).result();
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

    private static Result<List<Reading>> readings(Grammar grammar, List<String> lines) {
        return inOrder(lines.stream().map(line -> reading(grammar, line)).toList()).flatMap(readings -> unique(grammar,
                                                                                                               readings));
    }

    /// A line of a named key is read against that key's shape, any other against the generic line form and no further.
    private static Result<Reading> reading(Grammar grammar, String line) {
        var columns = columns(line);
        var key = keyOf(grammar, columns);

        return declared(grammar, key).map(shape -> named(grammar, shape, key, columns, line))
                       .or(() -> unlisted(grammar, key, columns, line));
    }

    /// The shape the grammar declares for the line: that of its key, or the one a file without keys has.
    private static Option<Shape> declared(Grammar grammar, Option<String> key) {
        return key.flatMap(grammar::declared)
                  .orElse(() -> bareShape(grammar));
    }

    private static Option<Shape> bareShape(Grammar grammar) {
        return grammar.declared(grammar.what())
                      .filter(shape -> !shape.keyed());
    }

    /// A key the grammar does not name: its line fits one of the generic forms or the file is unreadable; the value is not read.
    private static Result<Reading> unlisted(Grammar grammar, Option<String> key, List<String> columns, String line) {
        return Option.from(grammar.generic().stream().filter(shape -> fits(shape, key, columns)).findFirst())
                     .toResult(notALine(grammar, line))
                     .map(_ -> Reading.reading(key.or("")));
    }

    private static Result<Reading> named(Grammar grammar,
                                         Shape shape,
                                         Option<String> key,
                                         List<String> columns,
                                         String line) {
        var name = shape.keyed()
                   ? key.or("")
                   : grammar.what();

        return fits(shape, key, columns)
               ? figures(grammar.what(), name, shape, columns).map(figures -> Reading.reading(name,
                                                                                              shape.variadic(),
                                                                                              figures))
               : notALine(grammar, line).result();
    }

    private static HostError.Malformed notALine(Grammar grammar, String line) {
        return HostError.Malformed.malformed(grammar.what(), "not a line of this file: " + line);
    }

    /// The figures of a named line: the one column of a fixed shape, every column from the first figure on of a variadic one.
    private static Result<List<Figure>> figures(String what, String name, Shape shape, List<String> columns) {
        var tokens = shape.variadic()
                     ? columns.subList(shape.value(), columns.size())
                     : List.of(columns.get(shape.value()));

        return inOrder(tokens.stream().map(token -> figure(what, name, shape, token)).toList());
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

    /// The columns are the shape's: its count (at least that for a variadic one), the key where it has one, the unit where it has
    /// one.
    private static boolean fits(Shape shape, Option<String> key, List<String> columns) {
        return arityFits(shape, columns)
               && (key.isPresent() || !shape.keyed())
               && unitFits(shape, columns);
    }

    private static boolean arityFits(Shape shape, List<String> columns) {
        return shape.variadic()
               ? columns.size() >= shape.arity()
               : columns.size() == shape.arity();
    }

    private static boolean unitFits(Shape shape, List<String> columns) {
        return shape.unit() == Unit.NONE || columns.getLast()
                                                   .equals(shape.unit().token());
    }

    /// The kernel repeats no key of these files, named or not: a repeated one is not a table this grammar reads.
    private static Result<List<Reading>> unique(Grammar grammar, List<Reading> readings) {
        return distinctKeys(readings) == readings.size()
               ? success(readings)
               : HostError.Malformed.malformed(grammar.what(),
                                               "a key is repeated")
                                    .result();
    }

    private static long distinctKeys(List<Reading> readings) {
        return readings.stream()
                       .map(Reading::key)
                       .distinct()
                       .count();
    }

    private static Result<List<Reading>> present(Grammar grammar, List<Reading> readings) {
        return Option.from(grammar.required().stream().filter(key -> !isNamed(readings, key)).findFirst()).fold(() -> success(readings),
                                                                                                                key -> HostError.Unreadable.unreadable(grammar.what(),
                                                                                                                                                       "no field " + key
                                                                                                                                                      + ", the read is cut short")
                                                                                                                                           .result());
    }

    private static boolean isNamed(List<Reading> readings, String key) {
        return readings.stream()
                       .anyMatch(reading -> reading.kind() != Kind.UNLISTED && reading.key()
                                                                                      .equals(key));
    }

    private static HostTable assembled(Grammar grammar, List<Reading> readings) {
        return HostTable.hostTable(grammar.what(),
                                   readings.stream()
                                           .filter(reading -> reading.kind() == Kind.FIXED)
                                           .collect(Collectors.toMap(Reading::key,
                                                                     reading -> reading.figures()
                                                                                       .getFirst())),
                                   readings.stream()
                                           .filter(reading -> reading.kind() == Kind.VARIADIC)
                                           .collect(Collectors.toMap(Reading::key, Reading::figures)));
    }

    private static List<String> columns(String line) {
        return line.isBlank()
               ? List.of()
               : List.of(line.split("\\s+"));
    }

    record unused() implements HostText {}
}
