package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S2-PARSE for the WP6 text reads, through the drift guard that consumes each file (`Drift.read` over `DriftFixture`): every
/// file has one grammar and one parser, so a line that fits no form, a required key missing or of the wrong arity, makes the whole
/// read fail, and a well-formed line of a key the guard does not read is read and its value never looked at. Each required key
/// is also tried as the LAST line, where a reader that skips its last line would see it as missing.
class DriftGrammarTest {
    /// One file of the drift guard: where it is on the fake host, its valid lines, the lines the guard needs (`required`, the ones
    /// with a fixed number of columns `fixed`), and lines of keys the guard does not read (`unlisted`).
    enum Source {
        SELF_STATUS(HostPath.PROC_SELF_STATUS.path(), status(), List.of(1, 2, 3), List.of(1, 2), List.of("Foo:\t12 kB", "Cpus_allowed_list:\t0-3,5")),
        MANAGER_STATUS(HostPath.PROC_STATUS.of(DriftFixture.MANAGER_PID),
                       status(),
                       List.of(1, 2, 3),
                       List.of(1, 2),
                       List.of("Foo:\t12 kB", "Cpus_allowed_list:\t0-3,5")),
        MIN_FREE_KBYTES(HostPath.VM_MIN_FREE_KBYTES.path(), List.of(DriftFixture.MIN_FREE + ""), List.of(0), List.of(0), List.of()),
        WATERMARK_SCALE_FACTOR(HostPath.VM_WATERMARK_SCALE_FACTOR.path(),
                               List.of(DriftFixture.WATERMARK_SCALE + ""),
                               List.of(0),
                               List.of(0),
                               List.of()),
        EVENTS(HostPath.CGROUP_EVENTS.in("system.slice").unwrap(), List.of("populated 1", "frozen 0"), List.of(0), List.of(0), List.of("other 7", "other_two lots")),
        OOM_GROUP(HostPath.CGROUP_OOM_GROUP.in("temper.slice").unwrap(), List.of("0"), List.of(0), List.of(0), List.of());
        final String path;
        final List<String> lines;
        final List<Integer> required;
        final List<Integer> fixed;
        final List<String> unlisted;

        Source(String path, List<String> lines, List<Integer> required, List<Integer> fixed, List<String> unlisted) {
            this.path = path;
            this.lines = lines;
            this.required = required;
            this.fixed = fixed;
            this.unlisted = unlisted;
        }

        private static List<String> status() {
            return List.of("Name:\tjava", "Uid:\t1001\t1001\t1001\t1001", "Gid:\t1001\t1001\t1001\t1001", "Groups:\t1001 ", "Threads:\t4");
        }

        boolean isStatus() {
            return this == SELF_STATUS || this == MANAGER_STATUS;
        }

        /// A line that fits no form of the file, in the file's own spelling.
        String foreign() {
            return isStatus()
                   ? "Foo 12"
                   : this == EVENTS
                     ? "Foo 1 2"
                     : "Foo 12 bar";
        }
    }

    private static String text(List<String> lines) {
        return String.join("\n", lines) + "\n";
    }

    private static boolean reads(Path dir, Source source, List<String> lines) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(source.path, text(lines));
        return fixture.read().isSuccess();
    }

    /// The line with its first figure (the column after the key, or the only column of a bare figure) replaced by text.
    private static String withFigureReplaced(String line) {
        var columns = line.trim().split("\\s+");

        columns[columns.length == 1 ? 0 : 1] = "lots";
        return String.join(" ", columns);
    }

    /// The line less its last column; a line of one column is left empty.
    private static String withoutLastColumn(String line) {
        var trimmed = line.trim();

        return trimmed.matches("\\S+")
               ? ""
               : trimmed.replaceFirst("\\s+\\S+$", "");
    }

    private static List<String> copy(List<String> lines) {
        return new ArrayList<>(lines);
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void theValidFileIsRead(Source source, @TempDir Path dir) {
        assertThat(reads(dir, source, source.lines)).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void eachRequiredKeyAsTheLastLineIsStillRead(Source source, @TempDir Path dir) {
        var problems = new ArrayList<String>();

        for (var index : source.required) {
            var lines = copy(source.lines);

            lines.add(lines.remove((int) index));
            if (!reads(dir, source, lines)) {
                problems.add(source + " refused with line " + index + " last");
            }
        }
        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void eachRequiredKeyMissingMakesTheReadFail(Source source, @TempDir Path dir) {
        var problems = new ArrayList<String>();

        for (var index : source.required) {
            var lines = copy(source.lines);

            lines.remove((int) index);
            if (reads(dir, source, lines)) {
                problems.add(source + " read without line " + index);
            }
        }
        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void aLineThatFitsNoFormMakesTheWholeFileUnreadableWhereverItStands(Source source, @TempDir Path dir) {
        var problems = new ArrayList<String>();

        for (var index = 0; index <= source.lines.size(); index++) {
            var lines = copy(source.lines);

            lines.add(index, source.foreign());
            if (reads(dir, source, lines)) {
                problems.add(source + " read despite `" + source.foreign() + "` at " + index);
            }
        }
        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void aWellFormedLineOfAKeyTheGuardDoesNotReadIsReadWhereverItStands(Source source, @TempDir Path dir) {
        var problems = new ArrayList<String>();

        for (var line : source.unlisted) {
            for (var index = 0; index <= source.lines.size(); index++) {
                var lines = copy(source.lines);

                lines.add(index, line);
                if (!reads(dir, source, lines)) {
                    problems.add(source + " refused `" + line + "` at " + index);
                }
            }
        }
        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void aRequiredKeyOfTheWrongArityMakesTheReadFail(Source source, @TempDir Path dir) {
        var problems = new ArrayList<String>();

        for (var index : source.fixed) {
            var line = source.lines.get(index);
            var shorter = copy(source.lines);
            var longer = copy(source.lines);

            shorter.set(index, withoutLastColumn(line));
            longer.set(index, line.trim() + " 1");
            if (reads(dir, source, shorter)) {
                problems.add(source + " read with a column less on line " + index);
            }
            if (reads(dir, source, longer)) {
                problems.add(source + " read with a column more on line " + index);
            }
        }
        assertThat(problems).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void aFigureThatIsNotANumberMakesTheReadFail(Source source, @TempDir Path dir) {
        var problems = new ArrayList<String>();

        for (var index : source.required) {
            var lines = copy(source.lines);

            lines.set(index, withFigureReplaced(lines.get(index)));
            if (reads(dir, source, lines)) {
                problems.add(source + " read with `lots` on line " + index);
            }
        }
        assertThat(problems).isEmpty();
    }

    private static final String GIT = "temper.slice/user@1001.service/temper.slice/temper-git.slice";

    @Test
    void anEmptyGroupsLineIsNoGroupAndTheReadStillSucceeds(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), "Uid:\t1001\t1001\t1001\t1001\nGid:\t1001\t1001\t1001\t1001\nGroups:\t\n");
        fixture.host.file(HostPath.PROC_STATUS.of(DriftFixture.MANAGER_PID), "Uid:\t1001\t1001\t1001\t1001\nGid:\t1001\t1001\t1001\t1001\nGroups:\n");
        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void aGroupsLineWithAnIdThatIsNotANumberMakesTheReadFail(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), "Uid:\t1001\t1001\t1001\t1001\nGid:\t1001\t1001\t1001\t1001\nGroups:\t1001 docker\n");
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void anOomGroupThatIsNotANumberMakesTheReadFailInsteadOfReadingAsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.CGROUP_OOM_GROUP.in("temper.slice").unwrap(), "yes\n");
        assertThat(fixture.read().isFailure()).isTrue();
    }

    @Test
    void theRealUidIsTheFirstOfTheFourIds(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.host.file(HostPath.PROC_SELF_STATUS.path(), "Uid:\t1001\t5\t6\t7\nGid:\t1001\t1001\t1001\t1001\nGroups:\t\n");
        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void aPopulatedFlagOtherThanOneIsNoProcessInTheSubtree(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir).cgroup("cache.mount", false, DriftFixture.MIB);

        fixture.host.file(HostPath.CGROUP_EVENTS.in("cache.mount").unwrap(), "populated 2\n");
        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void anOomGroupOtherThanZeroIsDrift(@TempDir Path dir) {
        assertThat(DriftFixture.clean(dir).oomGroup("init.scope", 2).readOk().headroomZero()).isTrue();
    }

    @Test
    void theScopeOfTheAgentsOwnGitCommand_isKilledAsAWhole_andIsNoDrift(@TempDir Path dir) {
        assertThat(withGitScope(dir).readOk().differences()).isEmpty();
    }

    @Test
    void anOomGroupOfTheGitSliceItself_orOfAScopeElsewhere_isDrift(@TempDir Path dir, @TempDir Path other) {
        assertThat(withGitScope(dir).oomGroup(GIT, 1).readOk().headroomZero()).isTrue();
        assertThat(DriftFixture.clean(other).cgroup("temper.slice/run-r1.scope", true, 0).oomGroup("temper.slice/run-r1.scope", 1).readOk().headroomZero()).isTrue();
    }

    private static DriftFixture withGitScope(Path dir) {
        return DriftFixture.clean(dir).cgroup(GIT, true, 0).cgroup(GIT + "/run-r1.scope", true, 0).oomGroup(GIT + "/run-r1.scope", 1);
    }
}
