package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.guard.Alarm;

import static org.assertj.core.api.Assertions.assertThat;

/// The three guards read together at one poll: both alarms may be open at once, each in a fixed order, and the poll body's
/// fields come from the same read.
class GuardsCombineUnitTest {
    @Test
    void aCleanHostReadsNothingOpen(@TempDir Path root) {
        var reading = GuardFixture.readOk(GuardFixture.pinnedUncharged(root, 10_000), GuardFixture.terms(20_000 * 1024L, Option.some(0L)));

        assertThat(reading.alarms()).isEmpty();
        assertThat(reading.headroomZero()).isFalse();
        assertThat(reading.refusesOffers()).isFalse();
        assertThat(reading.reserveUsed()).isEqualTo(10_000 * 1024L);
        assertThat(reading.diskFree()).isEqualTo(50_000);
    }

    @Test
    void bothAlarmsOpenTogetherInTheOrderArcThenReserve(@TempDir Path root) {
        var host = GuardFixture.zfs(GuardFixture.pinnedUncharged(root, 30_000), "0", 0);
        var reading = GuardFixture.read(host, GuardFixture.terms(20_000 * 1024L, Option.some(0L)), _ -> Result.success(1L)).unwrap();

        assertThat(reading.alarms()).containsExactly(Alarm.ARC_UNCAPPED, Alarm.RESERVE_LOW);
        assertThat(reading.headroomZero()).isTrue();
        assertThat(reading.refusesOffers()).isTrue();
    }

    @Test
    void reserveAloneZeroesHWithoutTheArcAlarm(@TempDir Path root) {
        var reading = GuardFixture.readOk(GuardFixture.pinnedUncharged(root, 30_000), GuardFixture.terms(20_000 * 1024L, Option.some(0L)));

        assertThat(reading.alarms()).containsExactly(Alarm.RESERVE_LOW);
        assertThat(reading.headroomZero()).isTrue();
    }
}
