package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.Grammar.Field;
import org.pragmatica.temper.v2.agent.seam.Grammar.Form;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S2-PARSE-4 and C-S2-PARSE-5: the two forms of a file that is not lines of figures, read by the same one parser as every other file.
/// A text of one line (`/proc/<pid>/cgroup`: `0::` and an absolute path), a record of typed fields (`getent` rows) and a line of words
/// (`id -Gn`, the group names of the group set read). Each failure input is its own case: a text that fits neither is unreadable, never the first row, the last row or a smaller record.
class HostFormsTest {
    private static final String CGROUP = "0::/temper.slice/user@1001.service\n";
    private static final int PID = 4242;
    /// A record with a comma list and a number, the shape of a group row: the records form is pinned by it, whatever the host reads.
    private static final Grammar GROUP_ROW = Grammar.grammar("group row",
                                                             Form.records(":",
                                                                          List.of(Field.ANY_WORD,
                                                                                  Field.ANY_WORD,
                                                                                  Field.field("gid", Field.Kind.NUMBER),
                                                                                  Field.field("members", Field.Kind.LIST))));

    static Stream<Arguments> cgroupReads() {
        return Stream.of(Arguments.of(CGROUP, "/temper.slice/user@1001.service"),
                         Arguments.of("0::/\n", "/"),
                         Arguments.of("0::/a b/c\n", "/a b/c"));
    }

    static Stream<Arguments> cgroupRefused() {
        return Stream.of(Arguments.of("hybrid host, v1 rows then the unified row", "12:memory:/x\n0::/temper.slice\n"),
                         Arguments.of("hybrid host, unified row then a v1 row", CGROUP + "1:name=systemd:/x\n"),
                         Arguments.of("the same row twice", CGROUP + CGROUP),
                         Arguments.of("a v1 row only, no 0:: prefix", "1:name=systemd:/temper.slice\n"),
                         Arguments.of("a path with no prefix", "/temper.slice/user@1001.service\n"),
                         Arguments.of("another hierarchy id", "1::/temper.slice\n"),
                         Arguments.of("empty path", "0::\n"),
                         Arguments.of("relative path", "0::temper.slice/user@1001.service\n"),
                         Arguments.of("dot path", "0::./temper.slice\n"),
                         Arguments.of("empty text", ""),
                         Arguments.of("a bare line end", "\n"),
                         Arguments.of("a blank line", "   \n"),
                         Arguments.of("cut short, no line end", "0::/temper.slice"));
    }

    @ParameterizedTest(name = "reads {0}")
    @MethodSource("cgroupReads")
    void aUnifiedCgroupLineReadsAsItsAbsolutePath(String text, String path) {
        assertThat(HostText.table(Grammar.PROC_CGROUP, text).flatMap(table -> table.text()).unwrap()).isEqualTo(path);
    }

    @ParameterizedTest(name = "unreadable: {0}")
    @MethodSource("cgroupRefused")
    void aCgroupTextThatIsNotExactlyOneUnifiedLineWithAnAbsolutePathIsUnreadable(String why, String text) {
        assertThat(HostText.table(Grammar.PROC_CGROUP, text).isFailure()).as(why).isTrue();
    }

    @ParameterizedTest(name = "unreadable through the host file: {0}")
    @MethodSource("cgroupRefused")
    void theSameRefusalsHoldReadThroughTheHostPathEntry(String why, String text, @TempDir Path dir) {
        var host = FakeHost.under(dir).file(HostPath.PROC_CGROUP.of(PID), text);

        assertThat(HostText.read(host.files(), HostPath.PROC_CGROUP, PID).isFailure()).as(why).isTrue();
    }

    @Test
    void theCgroupEntryIsTheTextFormWithTheUnifiedLead() {
        assertThat(HostPath.PROC_CGROUP.grammar().form()).isEqualTo(Form.text("0::"));
    }

    @Test
    void theCgroupEntryReadsThroughTheHostPathEntry(@TempDir Path dir) {
        var host = FakeHost.under(dir).file(HostPath.PROC_CGROUP.of(PID), CGROUP);

        assertThat(HostText.read(host.files(), HostPath.PROC_CGROUP, PID).flatMap(table -> table.text()).unwrap())
                .isEqualTo("/temper.slice/user@1001.service");
    }

    /// A `getent` row grammar, a valid row, the field the agent reads, and a row of the wrong shape.
    enum Row {
        GROUP(GROUP_ROW, "docker:x:998:aether,temper\n", 4, 998),
        PASSWD(Grammar.PASSWD_ROW, "temper:x:1001:1002:Temper User:/home/temper:/bin/bash\n", 7, 1002);
        final Grammar grammar;
        final String row;
        final int fields;
        final long gid;

        Row(Grammar grammar, String row, int fields, long gid) {
            this.grammar = grammar;
            this.row = row;
            this.fields = fields;
            this.gid = gid;
        }

        /// The row with its `index`-th field (from 0) replaced.
        String with(int index, String field) {
            var parts = row.trim().split(":", -1);

            parts[index] = field;
            return String.join(":", parts) + "\n";
        }

        /// The row without its last field.
        String shorter() {
            var parts = row.trim().split(":", -1);

            return String.join(":", List.of(parts).subList(0, parts.length - 1)) + "\n";
        }

        /// The row with one field more.
        String longer() {
            return row.trim() + ":extra\n";
        }

        /// The column that holds the gid the agent reads.
        int gidColumn() {
            return this == GROUP ? 2 : 3;
        }
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void aRowOfTheExactFieldCountReadsItsGid(Row row) {
        assertThat(HostText.table(row.grammar, row.row).flatMap(table -> table.plain("gid")).unwrap()).isEqualTo(row.gid);
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void aRowWithAFieldMissingIsUnreadable(Row row) {
        assertThat(HostText.table(row.grammar, row.shorter()).isFailure()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void aRowWithAFieldMoreIsUnreadable(Row row) {
        assertThat(HostText.table(row.grammar, row.longer()).isFailure()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void aGidThatIsNotANumberIsUnreadable(Row row) {
        assertThat(HostText.table(row.grammar, row.with(row.gidColumn(), "docker")).isFailure()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void aGidWithNoFigureIsUnreadable(Row row) {
        assertThat(HostText.table(row.grammar, row.with(row.gidColumn(), "")).isFailure()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void aSecondRecordIsUnreadableNotTheFirstNorTheLast(Row row) {
        assertThat(HostText.table(row.grammar, row.row + row.row).isFailure()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void aSecondDifferentRecordIsUnreadable(Row row) {
        assertThat(HostText.table(row.grammar, row.row + row.with(row.gidColumn(), "5")).isFailure()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void noRecordIsUnreadable(Row row) {
        assertThat(HostText.table(row.grammar, "").isFailure()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void aRecordCutShortWithoutItsLineEndIsUnreadable(Row row) {
        assertThat(HostText.table(row.grammar, row.row.trim()).isFailure()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    void aBlankLineAroundTheRecordIsUnreadable(Row row) {
        assertThat(HostText.table(row.grammar, row.row + "\n").isFailure()).isTrue();
    }

    @Test
    void thePasswdUidIsCheckedAsANumberEvenThoughNoOneReadsIt() {
        assertThat(HostText.table(Grammar.PASSWD_ROW, Row.PASSWD.with(2, "temper")).isFailure()).isTrue();
    }

    @Test
    void anEmptyGroupReadsAsNoMembersNotAsNoRecord() {
        assertThat(HostText.table(GROUP_ROW, "docker:x:998:\n").flatMap(table -> table.names("members")).unwrap()).isEmpty();
    }

    @Test
    void theMembersAreTheCommaListInOrder() {
        assertThat(HostText.table(GROUP_ROW, Row.GROUP.row).flatMap(table -> table.names("members")).unwrap())
                .containsExactly("aether", "temper");
    }

    @ParameterizedTest
    @MethodSource("emptyMembers")
    void aMemberListWithAnEmptyNameIsUnreadable(String members) {
        assertThat(HostText.table(GROUP_ROW, Row.GROUP.with(3, members)).isFailure()).isTrue();
    }

    static Stream<String> emptyMembers() {
        return Stream.of("aether,,temper", ",aether", "aether,", ",");
    }

    @Test
    void aFieldThatIsNotNamedIsNotInTheTable() {
        var group = HostText.table(GROUP_ROW, Row.GROUP.row).unwrap();
        var passwd = HostText.table(Grammar.PASSWD_ROW, Row.PASSWD.row).unwrap();

        assertThat(group.word("name").isFailure()).isTrue();
        assertThat(group.plain("passwd").isFailure()).isTrue();
        assertThat(passwd.word("home").isFailure()).isTrue();
        assertThat(passwd.plain("shell").isFailure()).isTrue();
    }

    @Test
    void aNamedWordFieldIsKeptAndTheRestAreNot() {
        var grammar = Grammar.grammar("pair", Form.records(";", List.of(Field.field("name", Field.Kind.WORD), Field.ANY_WORD)));
        var table = HostText.table(grammar, "alpha;beta\n").unwrap();

        assertThat(table.word("name").unwrap()).isEqualTo("alpha");
        assertThat(table.word("beta").isFailure()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Foo 1\n", "Foo: 12 kB\n", "populated 1\n", "0::/x\n", "1\n", "a:b\n"})
    void anEntryThatIsNotReadAsTextRefusesAnyLineOfText(String text) {
        assertThat(HostText.table(Grammar.NO_TEXT, text).isFailure()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "\n\n"})
    void aRecordOfOneFieldStillNeedsExactlyOneRecord(String text) {
        var grammar = Grammar.grammar("one", Form.records(";", List.of(Field.ANY_WORD)));

        assertThat(HostText.table(grammar, text).isFailure()).isTrue();
        assertThat(HostText.table(grammar, "alpha\n").isSuccess()).isTrue();
    }

    @Test
    void theTableOfARecordHoldsOnlyItsNamedFields() {
        var group = HostText.table(GROUP_ROW, Row.GROUP.row).unwrap();
        var passwd = HostText.table(Grammar.PASSWD_ROW, Row.PASSWD.row).unwrap();

        assertThat(group.figures()).containsOnlyKeys("gid");
        assertThat(group.names()).containsOnlyKeys("members");
        assertThat(group.words()).isEmpty();
        assertThat(passwd.figures()).containsOnlyKeys("uid", "gid");
        assertThat(passwd.names()).isEmpty();
        assertThat(passwd.words()).isEmpty();
    }

    @Test
    void theRecordGrammarsAreOfTheRecordsForm() {
        assertThat(GROUP_ROW.form()).isInstanceOf(Form.Records.class);
        assertThat(Grammar.PASSWD_ROW.form()).isInstanceOf(Form.Records.class);
        assertThat(((Form.Records) GROUP_ROW.form()).fields()).hasSize(Row.GROUP.fields);
        assertThat(((Form.Records) Grammar.PASSWD_ROW.form()).fields()).hasSize(Row.PASSWD.fields);
    }

    @ParameterizedTest
    @MethodSource("groupNameReads")
    void aLineOfGroupNamesIsReadWordByWordInOrder(String text, List<String> names) {
        assertThat(HostText.table(Grammar.GROUP_NAMES, text).flatMap(table -> table.list()).unwrap()).containsExactlyElementsOf(names);
    }

    static Stream<Arguments> groupNameReads() {
        return Stream.of(Arguments.of("temper\n", List.of("temper")),
                         Arguments.of("temper docker\n", List.of("temper", "docker")),
                         Arguments.of("docker temper systemd-journal\n", List.of("docker", "temper", "systemd-journal")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "\n\n", "temper", "temper\ndocker\n", "temper\n\n", "temper  docker\n", " temper\n", "temper \n", " \n"})
    void aTextThatIsNotOneLineOfSingleSpacedWordsIsUnreadable(String text) {
        assertThat(HostText.table(Grammar.GROUP_NAMES, text).isFailure()).isTrue();
    }

    @Test
    void theGroupNamesGrammarIsOfTheWordsForm() {
        assertThat(Grammar.GROUP_NAMES.form()).isInstanceOf(Form.Words.class);
    }
}
