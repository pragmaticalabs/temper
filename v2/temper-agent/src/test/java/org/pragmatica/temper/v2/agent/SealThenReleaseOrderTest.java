package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.unit.UnitSettle;
import org.pragmatica.temper.v2.agent.window.OwnSnapshot;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// D801-802: the agent reads the window, seals the record, THEN stops the unit. One ordered log across the unit's `show`, the
/// window's reads, the record write and the stop pins the order; a stop is never issued for a ticket without a record.
class SealThenReleaseOrderTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    @Test
    void theUnitIsReadFirstThenTheWindowThenTheRecordIsWrittenAndOnlyThenTheUnitStopped(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED);

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(fixture.events.getFirst()).isEqualTo("show-unit");
        assertThat(fixture.events).containsOnlyOnce("write", "stop");
        assertThat(fixture.events.indexOf("write")).isGreaterThan(fixture.events.lastIndexOf("journal"));
        assertThat(fixture.events.indexOf("write")).isGreaterThan(fixture.events.lastIndexOf("docker-unit"));
        assertThat(fixture.events.indexOf("stop")).isGreaterThan(fixture.events.indexOf("write"));
        assertThat(fixture.events.getLast()).isEqualTo("stop");
    }

    /// C-398: a unit parked in `active`/`exited` is stopped by the seal BEFORE its window is read (`ExecStopPost`, the writer of the copy, runs inside that stop), and the release after the record is a separate, later stop.
    @Test
    void aParkedUnitIsStoppedForItsCopyBeforeTheWindowIsReadAndReleasedAfterTheRecord(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED);

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(fixture.events).containsOnlyOnce("settle-stop");
        assertThat(fixture.events.indexOf("settle-stop")).isGreaterThan(fixture.events.indexOf("show-unit"));
        assertThat(fixture.events.indexOf("settle-stop")).isLessThan(fixture.events.indexOf("write"));
    }

    /// C-398b: a refused or failed stop for the copy is the named cause `UnitSettle.STOP_FAILED` in the `unreadable` window, distinct from the missing-copy and hang-guard causes, and the seal still completes.
    @Test
    void aStopForTheCopyThatFailsSealsUnreadableWithItsOwnNamedCause(@TempDir Path root) throws Exception {
        var fixture = SealFixture.of(root, ENDED).settleStopFails(HostError.Unreadable.unreadable("temper-job-t00000000001", "identity mismatch").result());

        fixture.sealer().seal(fixture.job(false)).unwrap();

        var record = BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), java.nio.charset.StandardCharsets.UTF_8), TicketRecord.class).unwrap();
        assertThat(record.window()).isEqualTo(WindowKills.UNREADABLE);
        assertThat(record.cause().or("")).contains(UnitSettle.STOP_FAILED).doesNotContain(OwnSnapshot.COPY_MISSING).doesNotContain(UnitSettle.NOT_SETTLED);
    }

    @Test
    void aUnitThatAlreadyFailedIsNotStoppedForItsCopy(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 1));

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(fixture.events).doesNotContain("settle-stop");
    }

    @Test
    void theRecordIsNeverWrittenAfterTheStop(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED);

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(fixture.events.subList(fixture.events.indexOf("stop"), fixture.events.size())).doesNotContain("write");
    }

    @Test
    void aFailedRecordWriteNeverStopsTheUnit(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED).writeFails(HostError.Unreadable.unreadable("record.json", "disk full").result());

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(sealed.isFailure()).isTrue();
        assertThat(fixture.events).doesNotContain("stop");
    }

    @Test
    void aFailedStopLeavesTheRecordItSealed(@TempDir Path root) {
        Result<Unit> refused = HostError.Unreadable.unreadable("temper-job-t00000000001", "identity mismatch").result();
        var fixture = SealFixture.of(root, ENDED).stopFails(refused);

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(sealed.isFailure()).isTrue();
        assertThat(fixture.written).hasSize(1);
        assertThat(fixture.tickets.find(SealFixture.TICKET, "record.json").unwrap().isPresent()).isTrue();
    }

    @Test
    void aTicketWithoutARecordIsNotReleased(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED);

        var released = fixture.sealer().release(SealFixture.TICKET);

        assertThat(FixtureCauses.of(released)).isInstanceOf(UnitError.NotSealed.class);
        assertThat(fixture.events).doesNotContain("stop");
    }

    @Test
    void aSealedTicketIsReleasedByTheStopAlone(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED).alreadySealed("{}");

        fixture.sealer().release(SealFixture.TICKET).unwrap();

        assertThat(fixture.events).isEqualTo(List.of("stop"));
    }

    @Test
    void aSealedTicketIsNeverSealedAgainAndNothingIsReadWrittenOrStopped(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED).alreadySealed("{\"first\":true}");

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(FixtureCauses.of(sealed)).isInstanceOf(UnitError.AlreadySealed.class);
        assertThat(fixture.events).isEmpty();
        assertThat(fixture.written).isEmpty();
    }

    @Test
    void aUnitThatHasNotEndedIsNotSealedAndNotStopped(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.running());

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(FixtureCauses.of(sealed)).isInstanceOf(UnitError.NotEnded.class);
        assertThat(fixture.events).containsExactly("show-unit");
        assertThat(fixture.written).isEmpty();
    }
}
