package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.drift.DriftAlarm;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// `foreign-in-queue` (D702-704), unit twin of `ForeignInQueueTest` (S2.md 111-113): a child of `temper.slice` that is not
/// `user@<T>.service`, `temper-iso-*.slice` or `temper-bg.slice` is counted and alarmed, never touched, and is not drift (it
/// sits in the residue, which is safe).
class ForeignInQueueUnitTest {
    @Test
    void thePartysOwnChildrenAreNotForeign(@TempDir Path dir) {
        var reading = DriftFixture.clean(dir).readOk();

        assertThat(reading.foreign()).isEmpty();
        assertThat(reading.foreign().size()).isZero();
        assertThat(reading.alarms()).doesNotContain(DriftAlarm.FOREIGN_IN_QUEUE);
    }

    @Test
    void aLoginsContainerUnderTheQueueSliceIsCountedAndAlarmedButNotDrift(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.cgroup("temper.slice/docker-abc123.scope", true, 4096L * DriftFixture.MIB);
        var reading = fixture.readOk();

        assertThat(reading.foreign()).containsExactly("docker-abc123.scope");
        assertThat(reading.foreign().size()).isEqualTo(1);
        assertThat(reading.alarms()).containsExactly(DriftAlarm.FOREIGN_IN_QUEUE);
        assertThat(reading.headroomZero()).isFalse();
    }

    @Test
    void anotherUidsManagerIsForeign(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.cgroup("temper.slice/user@2000.service", true, DriftFixture.MIB);
        assertThat(fixture.readOk().foreign()).containsExactly("user@2000.service");
    }

    @Test
    void everyIsolatedSliceAndTheBreakGlassSliceIsTheirs(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.cgroup("temper.slice/temper-iso-9001.slice", true, DriftFixture.MIB)
               .cgroup("temper.slice/temper-iso-a-b.slice", true, DriftFixture.MIB);
        assertThat(fixture.readOk().foreign()).isEmpty();
    }

    @Test
    void aNameOnlySharingAPrefixIsForeign(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.cgroup("temper.slice/temper-iso-7.service", true, DriftFixture.MIB)
               .cgroup("temper.slice/temper-bg.slice.old", true, DriftFixture.MIB);
        assertThat(fixture.readOk().foreign()).containsExactlyInAnyOrder("temper-iso-7.service", "temper-bg.slice.old");
    }

    @Test
    void severalForeignChildrenAreAllCounted(@TempDir Path dir) {
        var fixture = DriftFixture.clean(dir);

        fixture.cgroup("temper.slice/a.scope", true, 1)
               .cgroup("temper.slice/b.service", true, 1);
        assertThat(fixture.readOk().foreign().size()).isEqualTo(2);
    }

    @Test
    void aForeignChildIsNeverTouchedAcrossThreePolls(@TempDir Path dir) throws Exception {
        var fixture = DriftFixture.clean(dir);

        fixture.cgroup("temper.slice/docker-abc123.scope", true, DriftFixture.MIB);
        var foreign = dir.resolve("." + HostPath.CGROUP_DIR.in("temper.slice/docker-abc123.scope").unwrap()).normalize();
        var before = Files.readString(foreign.resolve("memory.current"));

        for (var poll = 0; poll < 3; poll++) {
            assertThat(fixture.readOk().foreign()).containsExactly("docker-abc123.scope");
        }
        assertThat(Files.isDirectory(foreign)).isTrue();
        assertThat(Files.readString(foreign.resolve("memory.current"))).isEqualTo(before);
        assertThat(fixture.commands.calls()).allMatch(ForeignInQueueUnitTest::isARead);
    }

    private static boolean isARead(String line) {
        return line.startsWith("systemctl show ") || line.startsWith("systemctl --user show ") || line.startsWith("stat ")
               || line.startsWith("getent ") || line.startsWith("id -Gn ") || line.equals("crontab -l") || line.equals(DriftFixture.ATQ) || line.startsWith("docker -H ") && line.contains(" info ");
    }
}
