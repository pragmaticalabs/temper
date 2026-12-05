package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.drift.DriftAlarm;

import static org.assertj.core.api.Assertions.assertThat;

/// The passwd row of `temper` is the account the agent runs as (D689-692): the row's uid is the agent's own uid, else the primary gid read
/// from it is some other account's and the guard would look at the wrong user.
class DriftUidUnitTest {
    private static final String ROW_OF_UID_1005 = "temper:x:1005:1001::/home/temper:/bin/bash\n";

    @Test
    void aPasswdRowOfAnotherUidThanTheAgentsIsDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.PASSWD_ROW, 0, ROW_OF_UID_1005);
        var reading = fixture.readOk();

        assertThat(reading.headroomZero()).isTrue();
        assertThat(reading.alarms()).contains(DriftAlarm.PARTITION_DRIFT);
        assertThat(reading.differences()).anyMatch(text -> text.contains("uid 1005") && text.contains("1001"));
    }

    @Test
    void aPasswdRowOfTheAgentsOwnUidIsQuiet(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.PASSWD_ROW, 0, "temper:x:1001:1001::/home/temper:/bin/bash\n");
        assertThat(fixture.readOk().differences()).isEmpty();
    }
}
