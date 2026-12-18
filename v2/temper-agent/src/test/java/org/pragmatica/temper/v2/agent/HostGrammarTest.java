package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.guard.Guards;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.Grammar.Form;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.window.EventCounts;
import org.pragmatica.temper.v2.agent.window.Vmstat;

import org.pragmatica.temper.v2.agent.seam.HostPathFlags;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;


/// C-S2-PARSE: every host text file has one grammar, and every line is read against it. The same obligations are asserted for
/// each of the ten files (`Host`), through the reader that consumes that file, so a grammar cannot be loosened for one file
/// only: a line that does not match, an unknown unit, a repeated key, a missing required key, a read cut short, and each
/// required key in the LAST line (a reader that skips its last line reads it as missing). The grammar table is the `Host` list:
/// its lines, its required lines, its unit lines.
class HostGrammarTest {
    private static final long RESERVE = 1L<< 40;
    private static final int PID = 4242;
    /// `/proc/<pid>/status`: `Uid:` and `Gid:` with their four ids and `Groups:` are the keys read.
    private static final List<String> STATUS = List.of("Uid:\t1000\t1000\t1000\t1000", "Gid:\t1000\t1000\t1000\t1000", "Groups:\t4 24 27");

    /// One host file: where it is, its valid lines, which of them the reader needs (`required`), which carry the `kB` unit
    /// (`kilobytes`), and the reader of the agent that consumes it.
    enum Host {
        MEMINFO(HostPath.MEMINFO.path(),
                List.of("MemTotal:       100000 kB",
                        "MemFree:        10000 kB",
                        "MemAvailable:   1 kB",
                        "KReclaimable:   3000 kB",
                        "HugePages_Total:       0"),
                List.of(0, 1, 3),
                List.of(0, 1, 2, 3),
                Host::guards),
        ROOT_MEMORY_STAT(HostPath.ROOT_MEMORY_STAT.path(),
                         List.of("anon 30720000",
                                 "file 20480000",
                                 "kernel 5120000",
                                 "sock 1024000",
                                 "slab_reclaimable 1024000",
                                 "shmem 77"),
                         List.of(0, 1, 2, 3, 4),
                         List.of(),
                         Host::guards),
        CGROUP_MEMORY_STAT(HostPath.CGROUP_MEMORY_STAT.in(Cgroups.QUEUE).unwrap(),
                           List.of("active_file 10",
                                   "inactive_file 20",
                                   "file_dirty 1",
                                   "file_writeback 1",
                                   "slab_reclaimable 2",
                                   "anon 111",
                                   "file 222"),
                           List.of(0, 1, 2, 3, 4),
                           List.of(),
                           Host::pinned),
        CGROUP_MEMORY_CURRENT(HostPath.CGROUP_MEMORY_CURRENT.in(Cgroups.QUEUE).unwrap(),
                              List.of("1000000"),
                              List.of(0),
                              List.of(),
                              Host::pinned),
        CGROUP_MEMORY_PEAK(HostPath.CGROUP_MEMORY_PEAK.in(Cgroups.QUEUE).unwrap(),
                           List.of("1000000"),
                           List.of(0),
                           List.of(),
                           Host::peak),
        CGROUP_MEMORY_MAX(HostPath.CGROUP_MEMORY_MAX.in(Cgroups.QUEUE).unwrap(),
                          List.of("13958643712"),
                          List.of(0),
                          List.of(),
                          Host::memoryMax),
        ARC_MAX(HostPath.ARC_MAX.path(), List.of("8192000"), List.of(0), List.of(), Host::guards),
        ARCSTATS(HostPath.ARCSTATS.path(),
                 List.of("13 1 0x01 123 33456 1234 5678",
                         "name                            type data",
                         "hits                            4    1000",
                         "size                            4    4096",
                         "c_max                           4    9"),
                 List.of(0, 1, 3),
                 List.of(),
                 Host::guards),
        VMSTAT(HostPath.VMSTAT.path(),
               List.of("nr_free_pages 123", "oom_kill 2", "pgfault 9"),
               List.of(1),
               List.of(),
               Vmstat::oomKill),
        CGROUP_MEMORY_EVENTS(HostPath.CGROUP_MEMORY_EVENTS.in(Cgroups.QUEUE).unwrap(),
                             List.of("low 0", "high 0", "max 4", "oom 3", "oom_kill 2", "oom_group_kill 0"),
                             List.of(3, 4),
                             List.of(),
                             files -> Host.events(files, HostPath.CGROUP_MEMORY_EVENTS)),
        CGROUP_MEMORY_EVENTS_LOCAL(HostPath.CGROUP_MEMORY_EVENTS_LOCAL.in(Cgroups.QUEUE).unwrap(),
                                   List.of("low 0", "high 0", "max 4", "oom 3", "oom_kill 2", "oom_group_kill 0"),
                                   List.of(3, 4),
                                   List.of(),
                                   files -> Host.events(files, HostPath.CGROUP_MEMORY_EVENTS_LOCAL)),
        PROC_SELF_STATUS(HostPath.PROC_SELF_STATUS.path(), STATUS, List.of(0, 1, 2), List.of(), Host::selfStatus),
        PROC_STATUS(HostPath.PROC_STATUS.of(PID), STATUS, List.of(0, 1, 2), List.of(), Host::pidStatus),
        VM_MIN_FREE_KBYTES(HostPath.VM_MIN_FREE_KBYTES.path(), List.of("67584"), List.of(0), List.of(), Host::minFreeKbytes),
        VM_WATERMARK_SCALE_FACTOR(HostPath.VM_WATERMARK_SCALE_FACTOR.path(),
                                  List.of("10"),
                                  List.of(0),
                                  List.of(),
                                  Host::watermarkScaleFactor),
        CGROUP_EVENTS(HostPath.CGROUP_EVENTS.in(Cgroups.QUEUE).unwrap(),
                      List.of("populated 1", "frozen 0"),
                      List.of(0),
                      List.of(),
                      Host::events),
        CGROUP_OOM_GROUP(HostPath.CGROUP_OOM_GROUP.in(Cgroups.QUEUE).unwrap(), List.of("0"), List.of(0), List.of(), Host::oomGroup);
        final String path;
        final List<String> lines;
        final List<Integer> required;
        final List<Integer> kilobytes;
        final Function<HostFiles, Result<?>> reader;
        Host(String path,
             List<String> lines,
             List<Integer> required,
             List<Integer> kilobytes,
             Function<HostFiles, Result<?>> reader) {
            this.path = path;
            this.lines = lines;
            this.required = required;
            this.kilobytes = kilobytes;
            this.reader = reader;
        }
        /// The lines whose key the grammar names, so the figure is read: the required ones, and the count `HugePages_Total`.
        List<Integer> declared() {
            return this == MEMINFO
                   ? List.of(0, 1, 3, 4)
                   : movable();
        }
        /// Well-formed lines of keys the grammar does not name, each with a value that is not a number.
        List<String> unlistedWithNoNumber() {
            return switch (this) {
                case MEMINFO -> List.of("Cached:         lots kB",
                                        "HugePages_Free:    lots",
                                        "Foo:   99999999999999999999 kB");
                case ROOT_MEMORY_STAT, CGROUP_MEMORY_STAT, VMSTAT, CGROUP_MEMORY_EVENTS, CGROUP_MEMORY_EVENTS_LOCAL -> List.of("foo lots",
                                                                                                                               "foo 99999999999999999999");
                case ARCSTATS -> List.of("foo                             4    lots",
                                         "bar                             lots 5");
                case PROC_SELF_STATUS, PROC_STATUS -> List.of("Name:\tnot a number",
                                                              "Cpus_allowed_list:\t0-3,5",
                                                              "State:\tS (sleeping)",
                                                              "VmPeak:\t99999999999999999999 kB");
                case CGROUP_EVENTS -> List.of("other_a lots", "other_b 99999999999999999999");
                default -> List.<String> of();
            };
        }
        /// Well-formed lines of keys the grammar does not name, with a number.
        List<String> unlisted() {
            return switch (this) {
                case MEMINFO -> List.of("Cached:         5 kB", "HugePages_Free:    3");
                case ROOT_MEMORY_STAT, CGROUP_MEMORY_STAT -> List.of("workingset_refault_anon 3");
                case ARCSTATS -> List.of("other                           4    7");
                case VMSTAT -> List.of("pgmajfault 4");
                case CGROUP_MEMORY_EVENTS, CGROUP_MEMORY_EVENTS_LOCAL -> List.of("future_key 5");
                case PROC_SELF_STATUS, PROC_STATUS -> List.of("Name:\ttemper", "Cpus_allowed_list:\t0-3,5", "Threads:\t4");
                case CGROUP_EVENTS -> List.of("other 7");
                default -> List.<String> of();
            };
        }
        /// Lines that break the file's generic line form (the key's suffix, the column count, the unit column).
        List<String> breakingTheGenericForm() {
            return switch (this) {
                case MEMINFO -> List.of("Foo 12", "Foo: 12 xB", "Foo: 1 2 3 kB", "Foo:");
                case ROOT_MEMORY_STAT, CGROUP_MEMORY_STAT, VMSTAT, CGROUP_MEMORY_EVENTS, CGROUP_MEMORY_EVENTS_LOCAL -> List.of("Foo",
                                                                                                                               "Foo 1 2");
                case ARCSTATS -> List.of("foo 4", "foo 4 5 6");
                case PROC_SELF_STATUS, PROC_STATUS -> List.of("Foo 12", "Foo");
                case CGROUP_EVENTS -> List.of("Foo", "Foo 1 2");
                default -> List.of("Foo 12");
            };
        }
        /// The required lines that may stand last: the two header lines of `arcstats` stay first.
        List<Integer> movable() {
            return this == ARCSTATS
                   ? List.of(3)
                   : required;
        }

        /// The required lines of a fixed number of columns: `Groups:` takes 0..n figures, so it has no wrong arity (a token that is
        /// not a number is refused, which `anExtraColumnOnAnyLineIsRefused` pins); `Gid:` is variadic in the grammar and its count of four is
        /// held by `ProcStatus` (`GroupSetIsTemperOnlyTest`), so it has none here either.
        List<Integer> fixedArity() {
            return this == PROC_SELF_STATUS || this == PROC_STATUS
                   ? List.of(0)
                   : movable();
        }

        private static Result<?> guards(HostFiles files) {
            return Guards.read(files,
                               GuardFixture.PLENTY,
                               GuardFixture.terms(RESERVE, Option.some(0L)));
        }
        private static Result<?> pinned(HostFiles files) {
            return Cgroups.cgroups(files).pinned(Cgroups.QUEUE);
        }
        private static Result<?> events(HostFiles files, HostPath file) {
            return EventCounts.eventCounts(files, file, Cgroups.QUEUE);
        }
        private static Result<?> peak(HostFiles files) {
            return HostText.read(files, HostPath.CGROUP_MEMORY_PEAK, Cgroups.QUEUE).flatMap(HostTable::number);
        }
        private static Result<?> memoryMax(HostFiles files) {
            return Cgroups.cgroups(files).memoryMax(Cgroups.QUEUE);
        }

        /// The keys the drift guard reads of a status file: the real uid, the gids and the supplementary groups.
        private static Result<?> fields(HostTable table) {
            return Result.all(table.plain("Uid"), table.tokens("Gid"), table.tokens("Groups")).map((uid, gids, groups) -> groups);
        }

        private static Result<?> selfStatus(HostFiles files) {
            return HostText.read(files, HostPath.PROC_SELF_STATUS).flatMap(Host::fields);
        }

        private static Result<?> pidStatus(HostFiles files) {
            return HostText.read(files, HostPath.PROC_STATUS, PID).flatMap(Host::fields);
        }

        private static Result<?> minFreeKbytes(HostFiles files) {
            return HostText.read(files, HostPath.VM_MIN_FREE_KBYTES).flatMap(HostTable::number);
        }

        private static Result<?> watermarkScaleFactor(HostFiles files) {
            return HostText.read(files, HostPath.VM_WATERMARK_SCALE_FACTOR).flatMap(HostTable::number);
        }

        private static Result<?> events(HostFiles files) {
            return HostText.read(files, HostPath.CGROUP_EVENTS, Cgroups.QUEUE).flatMap(table -> table.plain("populated"));
        }

        /// The file is there in every case of this test, so `find` answers its text: the figure, or no table.
        private static Result<?> oomGroup(HostFiles files) {
            return HostText.find(files, HostPath.CGROUP_OOM_GROUP, Cgroups.QUEUE)
                           .flatMap(found -> found.toResult(HostError.Absent.absent("memory.oom.group")))
                           .flatMap(HostTable::number);
        }
    }

    private static String text(List<String> lines) {
        return String.join("\n", lines) + "\n";
    }

    /// Every host file valid, then `host` replaced by `text`.
    private static HostFiles with(Path root, Host host, String text) {
        var fake = FakeHost.under(root);

        for (var each : Host.values()) {
            fake.file(each.path, text(each.lines));
        }

        return fake.file(host.path, text)
                   .files();
    }

    private static List<String> with(List<String> lines, int index, String line) {
        var copy = new ArrayList<>(lines);

        copy.set(index, line);

        return copy;
    }

    private static List<String> inserted(List<String> lines, int index, String line) {
        var copy = new ArrayList<>(lines);

        copy.add(index, line);

        return copy;
    }

    private static List<String> removed(List<String> lines, int index) {
        var copy = new ArrayList<>(lines);

        copy.remove(index);

        return copy;
    }

    private static List<String> lastOne(List<String> lines, int index) {
        var copy = new ArrayList<>(lines);

        copy.add(copy.remove(index));

        return copy;
    }

    private static void refused(Path root, Host host, String label, String text, List<String> problems) {
        if (host.reader.apply(with(root, host, text)).isSuccess()) {
            problems.add(host + " read despite: " + label);
        }
    }

    private static void read(Path root, Host host, String label, String text, List<String> problems) {
        if (host.reader.apply(with(root, host, text)).isFailure()) {
            problems.add(host + " refused though valid: " + label);
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void theValidFileIsRead(Host host, @TempDir Path root) {
        assertThat(host.reader.apply(with(root, host, text(host.lines))).isSuccess()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void eachRequiredLineAsTheLastLineIsStillRead(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();

        for (var index : host.movable()) {
            read(root, host, "line " + index + " last", text(lastOne(host.lines, index)), problems);
        }

        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void eachRequiredLineMissingIsRefused(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();

        for (var index : host.required) {
            refused(root, host, "line " + index + " removed", text(removed(host.lines, index)), problems);
        }

        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aReadCutShortInItsLastLineIsRefusedWhicheverLineIsLast(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();

        refused(root, host, "no line end", String.join("\n", host.lines), problems);
        refused(root, host, "empty", "", problems);
        for (var index : host.movable()) {
            var whole = text(lastOne(host.lines, index));

            refused(root,
                    host,
                    "required line " + index + " last, no line end",
                    whole.substring(0, whole.length() - 1),
                    problems);
        }

        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void anExtraColumnOnAnyLineIsRefused(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();

        for (var index = 0; index < host.lines.size(); index++) {
            refused(root,
                    host,
                    "extra column on line " + index,
                    text(with(host.lines, index, host.lines.get(index) + " extra")),
                    problems);
        }

        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aLineOutsideTheGrammarIsRefusedAtAnyPosition(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();

        for (var index = 0; index <= host.lines.size(); index++) {
            refused(root, host, "garbage at " + index, text(inserted(host.lines, index, "garbage")), problems);
            refused(root, host, "blank line at " + index, text(inserted(host.lines, index, "")), problems);
        }

        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aRepeatedLineIsRefusedNotReadAsItsLastValue(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();

        for (var index = 0; index < host.lines.size(); index++) {
            if (host == Host.ARCSTATS && index == 1) {
                continue;  // the second header line repeated is an unlisted row `name type data`: see theSecondArcstatsHeaderLineRepeatedIsAnUnlistedRow
            }

            refused(root,
                    host,
                    "line " + index + " twice",
                    text(inserted(host.lines, index, host.lines.get(index))),
                    problems);
        }

        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aFigureThatIsNotANumberIsRefusedOnAnyDeclaredLine(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();

        for (var index : host.declared()) {
            var columns = host.lines.get(index).trim().split("\\s+");
            var line = host.lines.get(index).replace(columns[valueColumn(columns)], "lots");

            refused(root, host, "line " + index + " holds no number", text(with(host.lines, index, line)), problems);
        }

        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aNegativeFigureIsRefusedOnAnyDeclaredLineNotReadAsASmallerNumber(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();

        for (var index : host.declared()) {
            var columns = host.lines.get(index).trim().split("\\s+");
            var line = host.lines.get(index).replace(columns[valueColumn(columns)], "-5");

            refused(root, host, "line " + index + " holds -5", text(with(host.lines, index, line)), problems);
        }

        assertThat(problems).isEmpty();
    }

    @Test
    void aTokenOfCommandTextThatIsNegativeIsRefusedAndZeroIsNot() {
        assertThat(FakeHost.isUnreadable(HostText.number("NRestarts", "-5"))).isTrue();
        assertThat(HostText.number("NRestarts", "0").unwrap()).isZero();
    }

    /// The column holding the figure: the last one, or the one before the unit.
    private static int valueColumn(String[] columns) {
        return columns[columns.length - 1].equals("kB")
               ? columns.length - 2
               : columns.length - 1;
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aUnitOtherThanKbIsRefusedAndACountHasNone(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();

        for (var index : host.kilobytes) {
            var line = host.lines.get(index);

            refused(root,
                    host,
                    "xB on line " + index,
                    text(with(host.lines, index, line.replace(" kB", " xB"))),
                    problems);
            refused(root,
                    host,
                    "MB on line " + index,
                    text(with(host.lines, index, line.replace(" kB", " MB"))),
                    problems);
        }

        for (var index = 0; index < host.lines.size() && host.kilobytes.isEmpty(); index++) {
            var line = host.lines.get(index);

            refused(root, host, "a kB unit on line " + index, text(with(host.lines, index, line + " kB")), problems);
            refused(root,
                    host,
                    "an unknown unit on line " + index,
                    text(with(host.lines, index, line + " xB")),
                    problems);
        }

        if (host == Host.MEMINFO) {
            refused(root,
                    host,
                    "a count with the kB unit",
                    text(with(host.lines, 4, "HugePages_Total:       7 kB")),
                    problems);
            refused(root,
                    host,
                    "a count with an unknown unit",
                    text(with(host.lines, 4, "HugePages_Total:       7 xB")),
                    problems);
            refused(root, host, "MemFree with no unit", text(with(host.lines, 1, "MemFree:        10000")), problems);
            refused(root, host, "MemTotal with no unit", text(with(host.lines, 0, "MemTotal:       100000")), problems);
            refused(root, host, "KReclaimable with no unit", text(with(host.lines, 3, "KReclaimable:   3000")), problems);
            refused(root, host, "a key with no colon", text(with(host.lines, 0, "MemTotal       100000 kB")), problems);
            refused(root,
                    host,
                    "an unlisted key with no colon",
                    text(with(host.lines, 2, "MemAvailable   1 kB")),
                    problems);
            refused(root,
                    host,
                    "an unlisted count with no colon",
                    text(inserted(host.lines, 5, "HugePages_Free 3")),
                    problems);
        }

        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aWellFormedLineOfAKeyTheGrammarDoesNotNameIsAccepted(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();
        var extra = switch (host) {
            case MEMINFO -> List.of("Cached:         5 kB", "Active(anon):    7 kB", "HugePages_Free:    3");
            case ROOT_MEMORY_STAT, CGROUP_MEMORY_STAT -> List.of("workingset_refault_anon 3");
            case ARCSTATS -> List.of("other                           4    7");
            case VMSTAT -> List.of("pgmajfault 4");
            case CGROUP_MEMORY_EVENTS, CGROUP_MEMORY_EVENTS_LOCAL -> List.of("future_key 5");
            case PROC_SELF_STATUS, PROC_STATUS -> List.of("Name:\ttemper", "Cpus_allowed_list:\t0-3,5");
            case CGROUP_EVENTS -> List.of("other 7");
            default -> List.<String> of();
        };

        for (var line : extra) {
            read(root, host, "unlisted " + line, text(inserted(host.lines, host.lines.size(), line)), problems);
        }

        assertThat(problems).isEmpty();
    }

    @Test
    void theTableOfThisTestCoversEveryEntryOfHostPathWithItsGrammar() {
        for (var entry : textEntries()) {
            var host = List.of(Host.values()).stream()
                           .filter(each -> each.path.equals(pathOf(entry)))
                           .findFirst();

            assertThat(host).as(entry + " has a fixture").isPresent();
            assertThat(host.get().required).as(entry + " required lines")
                      .hasSize(entry.grammar().required().size() + entry.grammar().header().size());
        }
        assertThat(Host.values()).hasSize(textEntries().size());
    }

    /// The entries read as lines: a listed directory and a program have no grammar of their own, and an entry of the text or record
    /// form is covered by `HostFormsTest`.
    private static List<HostPath> textEntries() {
        return List.of(HostPath.values()).stream().filter(HostPathFlags::hasText).filter(entry -> entry.grammar().form().equals(Form.LINES)).toList();
    }

    private static String pathOf(HostPath entry) {
        return HostPathFlags.perPid(entry)
               ? entry.of(PID)
               : HostPathFlags.perCgroup(entry)
                 ? entry.in(Cgroups.QUEUE).unwrap()
                 : entry.path();
    }

    private static Grammar grammarOf(Host host) {
        return textEntries().stream()
                   .filter(entry -> host.path.equals(pathOf(entry)))
                   .findFirst()
                   .orElseThrow()
                   .grammar();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void theParserItselfRefusesATextThatLacksARequiredKey(Host host) {
        var grammar = grammarOf(host);

        assertThat(HostText.table(grammar, text(host.lines)).isSuccess()).isTrue();
        for (var index : host.required) {
            assertThat(HostText.table(grammar,
                                      text(removed(host.lines, index))).isFailure()).as(host + " without line " + index)
                      .isTrue();
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void anUnlistedKeysValueIsNeverReadSoANonNumberOrAnOverflowOnItsLineIsNotAnError(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();

        for (var line : host.unlistedWithNoNumber()) {
            read(root, host, "unlisted " + line, text(inserted(host.lines, host.lines.size(), line)), problems);
        }

        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void theTableHoldsNoValueOfAnUnlistedKeyAndAsksForNone(Host host) {
        var grammar = grammarOf(host);

        for (var line : host.unlisted()) {
            var table = HostText.table(grammar, text(inserted(host.lines, host.lines.size(), line))).unwrap();
            var key = line.trim().split("[:\\s]+") [0];

            assertThat(grammar.keys().keySet()).as(host + " names every key the table holds")
                      .containsAll(table.figures().keySet());
            assertThat(table.figures()).as(host + " holds " + key).doesNotContainKey(key);
            assertThat(table.plain(key).isFailure()).as(host + " plain " + key).isTrue();
            assertThat(table.bytes(key).isFailure()).as(host + " bytes " + key).isTrue();
        }
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void everyRequiredKeyIsDeclaredWithItsShape(Host host) {
        var grammar = grammarOf(host);

        assertThat(grammar.keys().keySet()).containsAll(grammar.required());
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aRequiredKeyWithTheWrongArityIsRefusedWhicheverColumnIsMissingOrExtra(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();

        for (var index : host.fixedArity()) {
            var line = host.lines.get(index);
            var cut = line.substring(0,
                                     line.trim().lastIndexOf(' ') < 0
                                     ? 0
                                     : line.trim().lastIndexOf(' '));

            refused(root, host, "line " + index + " lacks its last column", text(with(host.lines, index, cut)), problems);
            refused(root,
                    host,
                    "line " + index + " has one more column",
                    text(with(host.lines, index, line + " 1")),
                    problems);
            refused(root,
                    host,
                    "line " + index + " has one more kB column",
                    text(with(host.lines, index, line + " kB")),
                    problems);
        }

        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aLineBreakingTheGenericFormMakesTheWholeFileUnreadableWhereverItStands(Host host, @TempDir Path root) {
        var problems = new ArrayList<String>();
        var first = host == Host.ARCSTATS
                    ? 2
                    : 0;

        for (var line : host.breakingTheGenericForm()) {
            for (var index = first; index <= host.lines.size(); index++) {
                refused(root, host, "`" + line + "` at " + index, text(inserted(host.lines, index, line)), problems);
            }
        }

        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aWellFormedUnlistedLineIsReadAtAnyPositionAndNeverRefusedMerelyForBeingUnlisted(Host host,
                                                                                         @TempDir Path root) {
        var problems = new ArrayList<String>();
        var first = host == Host.ARCSTATS
                    ? 2
                    : 0;

        for (var line : host.unlisted()) {
            for (var index = first; index <= host.lines.size(); index++) {
                read(root, host, "`" + line + "` at " + index, text(inserted(host.lines, index, line)), problems);
            }
        }

        assertThat(problems).isEmpty();
    }

    @Test
    void theSecondArcstatsHeaderLineRepeatedIsAnUnlistedRowWhoseValueIsNeverRead() {
        var host = Host.ARCSTATS;
        var table = HostText.table(grammarOf(host), text(inserted(host.lines, 1, host.lines.get(1)))).unwrap();

        assertThat(table.figures()).containsOnlyKeys("size");
        assertThat(table.plain("name").isFailure()).isTrue();
    }

    @Test
    void aRequiredKeyThatTheGrammarDoesNotDeclareIsNeverSatisfiedByAnUnlistedLine() {
        var grammar = Grammar.grammar("t", ":", List.of(), Map.of(), List.of(Grammar.Shape.COUNT), List.of("Need"));

        assertThat(HostText.table(grammar, "Need: 5\n").isFailure()).isTrue();
    }

    @Test
    void aKeyedGrammarThatNamesAKeyLikeItsOwnWhatDoesNotApplyThatShapeToUnlistedKeys() {
        var grammar = Grammar.grammar("t",
                                      ":",
                                      List.of(),
                                      Map.of("t", Grammar.Shape.COUNT),
                                      List.of(Grammar.Shape.COUNT),
                                      List.of());
        var table = HostText.table(grammar, "Foo: lots\nt: 4\n").unwrap();

        assertThat(table.figures()).containsOnlyKeys("t");
    }

    @ParameterizedTest
    @EnumSource(Host.class)
    void aGrammarOfABareFigureHasNoGenericFormBecauseNoLineOfItEverReachesOne(Host host) {
        var grammar = grammarOf(host);
        var bare = grammar.keys().values().stream().anyMatch(shape -> !shape.keyed());

        assertThat(grammar.generic().isEmpty()).as(host + " generic form empty iff it holds a bare figure")
                  .isEqualTo(bare);
    }
}
