package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.guard.GuardReading;
import org.pragmatica.temper.v2.agent.guard.Guards;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;
import static org.pragmatica.temper.v2.agent.GuardFixture.DOCKER;
import static org.pragmatica.temper.v2.agent.GuardFixture.STATE;
import static org.pragmatica.temper.v2.agent.GuardFixture.TMP;
import static org.pragmatica.temper.v2.agent.WiredFixture.DISK_FLOOR;
import static org.pragmatica.temper.v2.agent.WiredFixture.WORKSPACE;

/// C-AD9-FS, LEVEL B: the agent admits only while EVERY filesystem a job or the agent writes to is above its floor: the job workspace
/// root, the agent state dir and the rootless docker data root. Paths on one filesystem (one `st_dev`) are read once; a filesystem
/// whose `st_dev` or free bytes cannot be read is `disk-low` (fail-closed), never a quiet pass and never a failed poll. Each input runs
/// through the production book (`HostBook`), so a refusal here is the `disk-low` the controller sees.
class HostBookRefusesOnEveryWriteRootTest {
    private static final long PLENTY = DISK_FLOOR * 100;
    private static final Refused DISK_LOW = Refused.refused(TicketId.fromWire("o00000000000"), "disk-low");

    private record Run(java.util.List<Refused> refused, int accepted, java.util.List<Alarm> alarms) {}

    private static Run offerOnce(Path root, FakeDisk disk) {
        var writer = new WiredFixture.RecordingWriter();
        var refusals = Refusals.refusals(_ -> {});
        var raised = new ArrayList<Alarm>();
        var host = WiredFixture.quiet(root);
        var book = WiredFixture.book(host, FakeTickets.empty(), disk, writer, refusals);
        var source = WiredFixture.source(host, FakeTickets.empty(), disk, refusals, raised);

        assertThat(source.snapshot(1).isSuccess()).as("the poll is answered, not failed").isTrue();
        assertThat(book.accept(BookFixture.offer("o00000000000", GIB)).isSuccess()).isTrue();
        return new Run(refusals.listed(), writer.accepted.size(), raised);
    }

    private static FakeDisk threeFilesystems(long workspaceFree, long stateFree, long dockerFree) {
        return FakeDisk.uniform(PLENTY)
                       .filesystem(WORKSPACE, 1, workspaceFree)
                       .filesystem(STATE, 2, stateFree)
                       .filesystem(DOCKER, 3, dockerFree);
    }

    @Test
    void theWorkspaceFilesystemFull_whileTheStateDirHasRoom_refusesDiskLow(@TempDir Path root) {
        var run = offerOnce(root, threeFilesystems(0, PLENTY, PLENTY));

        assertThat(run.refused()).containsExactly(DISK_LOW);
        assertThat(run.accepted()).isZero();
    }

    @Test
    void theStateDirFilesystemFull_whileTheWorkspaceHasRoom_refusesDiskLow(@TempDir Path root) {
        var run = offerOnce(root, threeFilesystems(PLENTY, DISK_FLOOR - 1, PLENTY));

        assertThat(run.refused()).containsExactly(DISK_LOW);
    }

    @Test
    void theDockerDataRootFull_refusesDiskLow(@TempDir Path root) {
        var run = offerOnce(root, threeFilesystems(PLENTY, PLENTY, DISK_FLOOR - 1));

        assertThat(run.refused()).containsExactly(DISK_LOW);
    }

    @Test
    void theJobTempDirFilesystemFull_whileHomeHasRoom_refusesDiskLow(@TempDir Path root) {
        var run = offerOnce(root, threeFilesystems(PLENTY, PLENTY, PLENTY).filesystem(TMP, 4, DISK_FLOOR - 1));

        assertThat(run.refused()).containsExactly(DISK_LOW);
        assertThat(run.accepted()).isZero();
    }

    @Test
    void statvfsFailingOnTheJobTempDir_refusesDiskLow_failClosed(@TempDir Path root) {
        var run = offerOnce(root, threeFilesystems(PLENTY, PLENTY, PLENTY).filesystem(TMP, 4, PLENTY).freeFails(TMP));

        assertThat(run.refused()).containsExactly(DISK_LOW);
    }

    @Test
    void everyRootExactlyAtTheFloor_accepts(@TempDir Path root) {
        var run = offerOnce(root, threeFilesystems(DISK_FLOOR, DISK_FLOOR, DISK_FLOOR));

        assertThat(run.refused()).isEmpty();
        assertThat(run.accepted()).isEqualTo(1);
    }

    @Test
    void statvfsFailingOnTheDockerRoot_refusesDiskLow_failClosed(@TempDir Path root) {
        var run = offerOnce(root, threeFilesystems(PLENTY, PLENTY, PLENTY).freeFails(DOCKER));

        assertThat(run.refused()).containsExactly(DISK_LOW);
        assertThat(run.accepted()).isZero();
    }

    @Test
    void theDeviceOfTheDockerRootUnreadable_refusesDiskLow_failClosed(@TempDir Path root) {
        var run = offerOnce(root, threeFilesystems(PLENTY, PLENTY, PLENTY).deviceFails(DOCKER));

        assertThat(run.refused()).containsExactly(DISK_LOW);
    }

    @Test
    void statvfsFailingOnTheWorkspace_refusesDiskLow_failClosed(@TempDir Path root) {
        var run = offerOnce(root, threeFilesystems(PLENTY, PLENTY, PLENTY).freeFails(WORKSPACE));

        assertThat(run.refused()).containsExactly(DISK_LOW);
    }

    @Test
    void rootsOnOneFilesystemThatIsFull_refuseDiskLow(@TempDir Path root) {
        var run = offerOnce(root, FakeDisk.uniform(DISK_FLOOR - 1));

        assertThat(run.refused()).containsExactly(DISK_LOW);
    }

    @Test
    void rootsOnOneFilesystem_areReadOnce(@TempDir Path root) {
        var disk = FakeDisk.uniform(PLENTY);

        var reading = Guards.read(WiredFixture.quiet(root).files(), disk, WiredFixture.terms().read().unwrap().guard());

        assertThat(reading.isSuccess()).isTrue();
        assertThat(disk.freeReads).as("three roots, one st_dev, one statvfs").containsExactly(WORKSPACE);
    }

    @Test
    void rootsOnTwoFilesystems_areReadOncePerFilesystem(@TempDir Path root) {
        var disk = FakeDisk.uniform(PLENTY).filesystem(DOCKER, 3, PLENTY);

        var reading = Guards.read(WiredFixture.quiet(root).files(), disk, WiredFixture.terms().read().unwrap().guard());

        assertThat(reading.isSuccess()).isTrue();
        assertThat(disk.freeReads).containsExactly(WORKSPACE, DOCKER);
    }

    @Test
    void theGuardReadReportsTheLeastFreeOfTheDistinctFilesystems(@TempDir Path root) {
        var disk = threeFilesystems(PLENTY, 7 * DISK_FLOOR, 9 * DISK_FLOOR);

        Result<GuardReading> reading = Guards.read(WiredFixture.quiet(root).files(), disk, WiredFixture.terms().read().unwrap().guard());

        assertThat(reading.unwrap().diskFree()).isEqualTo(7 * DISK_FLOOR);
        assertThat(reading.unwrap().refusesOffers()).isFalse();
    }
}
