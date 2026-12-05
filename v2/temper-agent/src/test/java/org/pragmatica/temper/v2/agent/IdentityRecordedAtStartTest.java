package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.UnitIdentityFile;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.unit.UnitStarter;

import org.pragmatica.temper.v2.protocol.record.TicketId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// The identity of the started unit (name, `FragmentPath`, `InvocationID`, from the one `show` after the start) is written to
/// `unit.json` once, at start; a ticket that has one is never started again, and an identity the disk cannot show is not absent.
class IdentityRecordedAtStartTest {
    private static UnitStarter starter(StopFixture host, UnitIdentitiesOf identities) {
        var argv = UnitArgv.unitArgv(UnitFixture.UID, UnitFixture.SCRIPT).unwrap();

        return UnitStarter.unitStarter(host, argv, identities.value(), IdentityStop.identityStop(host, identities.value()));
    }

    private interface UnitIdentitiesOf {
        UnitIdentities value();
    }

    @Test
    void theIdentityOfTheShownUnitIsRecordedAfterTheStartAndBeforeAnythingElseCanStopIt() {
        var host = new StopFixture();

        var started = starter(host, () -> host.identities).start(UnitFixture.offer("build", 2 * UnitFixture.GIB)).unwrap();

        assertThat(started).isEqualTo(StopFixture.STARTED);
        assertThat(host.identities.held.get("t1")).isEqualTo(StopFixture.STARTED);
        assertThat(host.commands.get(0)).startsWith("systemd-run --user --unit=temper-job-t1");
        assertThat(host.commands.get(1)).startsWith("systemctl --user show");
        assertThat(host.stopped()).isFalse();
    }

    @Test
    void unitJsonIsOnTheDiskReadableAndWrittenOnce(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("t1"));
        var host = new StopFixture();
        var file = UnitIdentityFile.unitIdentityFile(dir);

        starter(host, () -> file).start(UnitFixture.offer("build", 2 * UnitFixture.GIB)).unwrap();
        var first = Files.readAllBytes(dir.resolve("t1").resolve("unit.json"));
        var again = starter(host, () -> file).start(UnitFixture.offer("build", 2 * UnitFixture.GIB));

        assertThat(file.find(StopFixture.TICKET).unwrap()).isEqualTo(Option.some(StopFixture.STARTED));
        assertThat(UnitFixture.causeOf(again)).isInstanceOf(UnitError.AlreadyRecorded.class);
        assertThat(Files.readAllBytes(dir.resolve("t1").resolve("unit.json"))).isEqualTo(first);
        assertThat(host.commands.stream().filter(command -> command.startsWith("systemd-run")).count()).isEqualTo(1);
    }

    @Test
    void anAbsentUnitJsonIsNoneAndAnUnreadableOneIsAFailure(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("t1").resolve("unit.json"));
        Files.createDirectories(dir.resolve("t2"));
        var file = UnitIdentityFile.unitIdentityFile(dir);

        assertThat(file.find(TicketId.fromWire("t2")).unwrap()).isEqualTo(Option.none());
        assertThat(file.find(StopFixture.TICKET).isFailure()).isTrue();
    }

    @Test
    void aUnitThatIsNotLoadedAfterTheStartRecordsNothing() {
        var host = new StopFixture().showing(UnitShowFixture.notFound());

        var result = starter(host, () -> host.identities).start(UnitFixture.offer("build", 2 * UnitFixture.GIB));

        assertThat(UnitFixture.causeOf(result)).isInstanceOf(UnitError.NotStarted.class);
        assertThat(host.identities.held).isEmpty();
    }
}
