package org.pragmatica.temper.v2.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.agent.seam.HostRecords;
import org.pragmatica.temper.v2.agent.seam.HostRecords.Database;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S2-PARSE-5: a `getent` record is asked for through the command seam, three-way like `HostFiles.find`. Exit 0 and exactly one record
/// is read; exit 2 is proof the database has no record (absent, never an empty member list); any other exit, a command that cannot be
/// run, or a text that is not exactly one record is unreadable.
class HostRecordsTest {
    private static final String GROUP = "getent passwd temper";
    private static final String ROW = "temper:x:1001:998::/home/temper:/bin/bash\n";

    private static FakeCommands scripted(int exit, String output) {
        return new FakeCommands().on(GROUP, exit, output);
    }

    @Test
    void exitZeroAndOneRecordIsRead() {
        var found = HostRecords.find(scripted(0, ROW), Database.PASSWD, "temper").unwrap();

        assertThat(found.isPresent()).isTrue();
        assertThat(found.fold(() -> -1L, table -> table.plain("uid").unwrap())).isEqualTo(1001L);
    }

    @Test
    void theCommandIsGetentOfTheDatabaseAndTheKeyAsAnArgumentVector() {
        var commands = scripted(0, ROW);

        HostRecords.find(commands, Database.PASSWD, "temper");
        assertThat(commands.calls()).containsExactly(GROUP);
        assertThat(Database.PASSWD.argv("temper")).containsExactly("getent", "passwd", "temper");
    }

    @Test
    void exitTwoIsAbsentNotAnEmptyRecord() {
        var found = HostRecords.find(scripted(2, ""), Database.PASSWD, "temper").unwrap();

        assertThat(found.isEmpty()).isTrue();
    }

    @Test
    void exitTwoIsAbsentWhateverTheOutputSays() {
        assertThat(HostRecords.find(scripted(2, ROW), Database.PASSWD, "temper").unwrap().isEmpty()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 4, 127, 137, 255})
    void anyOtherExitIsUnreadableNeverAbsent(int exit) {
        var read = HostRecords.find(scripted(exit, ROW), Database.PASSWD, "temper");

        assertThat(ReadKind.of(read)).isEqualTo("unreadable");
    }

    @Test
    void aCommandThatCannotBeRunIsUnreadableNeverAbsent() {
        var commands = new FakeCommands().unstartable(GROUP);

        assertThat(ReadKind.of(HostRecords.find(commands, Database.PASSWD, "temper"))).isEqualTo("unreadable");
    }

    @Test
    void exitZeroWithASecondRecordIsUnreadable() {
        assertThat(HostRecords.find(scripted(0, ROW + ROW), Database.PASSWD, "temper").isFailure()).isTrue();
    }

    @Test
    void exitZeroWithNoRecordIsUnreadableNotAbsent() {
        assertThat(ReadKind.of(HostRecords.find(scripted(0, ""), Database.PASSWD, "temper"))).isNotEqualTo("absent").isNotEqualTo("read");
    }

    @Test
    void exitZeroWithTheWrongFieldCountIsUnreadable() {
        assertThat(HostRecords.find(scripted(0, "temper:x:1001\n"), Database.PASSWD, "temper").isFailure()).isTrue();
    }

    @Test
    void exitZeroWithAGidThatIsNotANumberIsUnreadable() {
        assertThat(HostRecords.find(scripted(0, "temper:x:1001:temper::/home/temper:/bin/bash\n"), Database.PASSWD, "temper").isFailure()).isTrue();
    }

    @Test
    void theGroupNamesAreAskedForByIdAsAnArgumentVector() {
        var commands = new FakeCommands().on("id -Gn temper", 0, "temper\n");

        assertThat(HostRecords.groupsOf(commands, "temper").unwrap()).containsExactly("temper");
        assertThat(commands.calls()).containsExactly("id -Gn temper");
    }

    @Test
    void theUserRecordReadsItsUidAndPrimaryGid() {
        var commands = new FakeCommands().on("getent passwd temper", 0, "temper:x:1001:998::/home/temper:/bin/bash\n");
        var row = HostRecords.find(commands, Database.PASSWD, "temper").unwrap().unwrap();

        assertThat(row.plain("uid").unwrap()).isEqualTo(1001L);
        assertThat(row.plain("gid").unwrap()).isEqualTo(998L);
    }
}
