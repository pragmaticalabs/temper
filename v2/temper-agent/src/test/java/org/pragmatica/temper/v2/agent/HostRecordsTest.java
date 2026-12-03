package org.pragmatica.temper.v2.agent;

import java.util.List;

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
    private static final String GROUP = "getent group 998";
    private static final String ROW = "docker:x:998:aether,temper\n";

    private static FakeCommands scripted(int exit, String output) {
        return new FakeCommands().on(GROUP, exit, output);
    }

    @Test
    void exitZeroAndOneRecordIsRead() {
        var found = HostRecords.find(scripted(0, ROW), Database.GROUP, "998").unwrap();

        assertThat(found.isPresent()).isTrue();
        assertThat(found.fold(() -> List.<String> of(), table -> table.names("members").unwrap())).containsExactly("aether", "temper");
    }

    @Test
    void theCommandIsGetentOfTheDatabaseAndTheKeyAsAnArgumentVector() {
        var commands = scripted(0, ROW);

        HostRecords.find(commands, Database.GROUP, "998");
        assertThat(commands.calls()).containsExactly(GROUP);
        assertThat(Database.PASSWD.argv("temper")).containsExactly("getent", "passwd", "temper");
    }

    @Test
    void exitTwoIsAbsentNotAnEmptyRecord() {
        var found = HostRecords.find(scripted(2, ""), Database.GROUP, "998").unwrap();

        assertThat(found.isEmpty()).isTrue();
    }

    @Test
    void exitTwoIsAbsentWhateverTheOutputSays() {
        assertThat(HostRecords.find(scripted(2, "docker:x:998:temper\n"), Database.GROUP, "998").unwrap().isEmpty()).isTrue();
    }

    @Test
    void theReadingEntryFailsAbsentWhereTheDatabaseHasNoRecord() {
        assertThat(ReadKind.of(HostRecords.read(scripted(2, ""), Database.GROUP, "998"))).isEqualTo("absent");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 4, 127, 137, 255})
    void anyOtherExitIsUnreadableNeverAbsent(int exit) {
        var read = HostRecords.find(scripted(exit, ROW), Database.GROUP, "998");

        assertThat(ReadKind.of(read)).isEqualTo("unreadable");
    }

    @Test
    void aCommandThatCannotBeRunIsUnreadableNeverAbsent() {
        var commands = new FakeCommands().unstartable(GROUP);

        assertThat(ReadKind.of(HostRecords.find(commands, Database.GROUP, "998"))).isEqualTo("unreadable");
    }

    @Test
    void exitZeroWithASecondRecordIsUnreadable() {
        assertThat(HostRecords.find(scripted(0, ROW + ROW), Database.GROUP, "998").isFailure()).isTrue();
    }

    @Test
    void exitZeroWithNoRecordIsUnreadableNotAbsent() {
        assertThat(ReadKind.of(HostRecords.find(scripted(0, ""), Database.GROUP, "998"))).isNotEqualTo("absent").isNotEqualTo("read");
    }

    @Test
    void exitZeroWithTheWrongFieldCountIsUnreadable() {
        assertThat(HostRecords.find(scripted(0, "docker:x:998\n"), Database.GROUP, "998").isFailure()).isTrue();
    }

    @Test
    void exitZeroWithAGidThatIsNotANumberIsUnreadable() {
        assertThat(HostRecords.find(scripted(0, "docker:x:docker:temper\n"), Database.GROUP, "998").isFailure()).isTrue();
    }

    @Test
    void theUserRecordReadsItsPrimaryGid() {
        var commands = new FakeCommands().on("getent passwd temper", 0, "temper:x:1001:998::/home/temper:/bin/bash\n");

        assertThat(HostRecords.read(commands, Database.PASSWD, "temper").flatMap(table -> table.plain("gid")).unwrap()).isEqualTo(998L);
    }
}
