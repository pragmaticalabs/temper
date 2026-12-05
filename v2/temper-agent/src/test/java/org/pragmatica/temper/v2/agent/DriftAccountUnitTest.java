package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.drift.DriftAlarm;

import static org.assertj.core.api.Assertions.assertThat;

/// A missing passwd row for `temper` (D689-692) is a difference from the terms ("drift is what the terms do not say"), never a quiet
/// read and never an `Absent` failure (CTO rejected guess 13).
class DriftAccountUnitTest {
    @Test
    void aMissingPasswdRowForTemperIsDriftNotAFailure(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.commands.on(DriftFixture.PASSWD_ROW, 2, "");
        var reading = fixture.readOk();

        assertThat(reading.headroomZero()).isTrue();
        assertThat(reading.alarms()).contains(DriftAlarm.PARTITION_DRIFT);
        assertThat(reading.differences()).anyMatch(text -> text.contains("passwd") && text.contains("temper"));
    }
}
