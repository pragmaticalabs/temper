package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// IP's entry-point reads (D693-698): `crontab -l` must print the refusal text (matched on the text, never on the exit status),
/// and `atq` must be absent or refuse. The host row for the permitted arms is `IpEntryPointsDriftTest` (facts file).
class EntryPointsDriftUnitTest {
    @Test
    void theRefusalTextWithAnyExitStatusIsQuiet(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.CRONTAB, 0, DriftFixture.CRON_REFUSAL);
        assertThat(fixture.readOk().headroomZero()).isFalse();
        fixture.commands.on(DriftFixture.CRONTAB, 1, DriftFixture.CRON_REFUSAL);
        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void noCrontabForTemperIsDriftEvenThoughTheExitStatusIsNonZero(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.CRONTAB, 1, "no crontab for temper\n");
        assertThat(fixture.readOk().differences()).containsExactly("crontab -l for uid temper: exit 1 without the refusal text, the terms say it is refused");
    }

    @Test
    void aCrontabListingIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.CRONTAB, 0, "* * * * * /bin/true\n");
        assertThat(fixture.readOk().headroomZero()).isTrue();
    }

    @Test
    void aRefusalForAnotherUserIsNotTempersRefusal(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.CRONTAB, 1, "You (aether) are not allowed to use this program (crontab)\n");
        assertThat(fixture.readOk().headroomZero()).isTrue();
    }

    @Test
    void anAtqThatIsNotInstalledIsTheFenceByAbsenceAndIsNeverRun(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        assertThat(fixture.readOk().headroomZero()).isFalse();
        assertThat(fixture.commands.calls()).doesNotContain(DriftFixture.ATQ);
    }

    @Test
    void anAtqThatRefusesIsQuiet(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir).atqInstalled();

        fixture.commands.on(DriftFixture.ATQ, 1, "You do not have permission to use at.\n");
        assertThat(fixture.readOk().headroomZero()).isFalse();
    }

    @Test
    void anAtqThatListsIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir).atqInstalled();

        fixture.commands.on(DriftFixture.ATQ, 0, "");
        assertThat(fixture.readOk().differences()).containsExactly("atq for uid temper: exit 0, the terms say it is refused");
    }
}
