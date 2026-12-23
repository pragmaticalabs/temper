package org.pragmatica.temper.v2.agent;

import org.pragmatica.lang.Result;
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

        return UnitStarter.unitStarter(host, StopFixture.MANAGER, argv, identities.value(), IdentityStop.identityStop(host, StopFixture.MANAGER, identities.value()), BookFixture.AGENT_CG, id -> Result.success(Option.none()));
    }

    private interface UnitIdentitiesOf {
        UnitIdentities value();
    }

    @Test
    void theIdentityOfTheShownUnitIsRecordedAfterTheStartAndBeforeAnythingElseCanStopIt() {
        var host = new StopFixture();

        var started = UnitFixture.started(starter(host, () -> host.identities), UnitFixture.offer("build", 2 * UnitFixture.GIB)).unwrap();

        assertThat(started).isEqualTo(StopFixture.STARTED);
        assertThat(host.identities.held.get("t00000000001")).isEqualTo(StopFixture.STARTED);
        assertThat(host.commands.get(1)).startsWith("env XDG_RUNTIME_DIR=/run/user/1001 systemd-run --user --unit=temper-job-t00000000001");
        assertThat(host.commands.get(2)).startsWith(StopFixture.CTL + "show");
        assertThat(host.stopped()).isFalse();
    }

    @Test
    void unitJsonIsOnTheDiskReadableAndWrittenOnce(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("t00000000001"));
        var host = new StopFixture();
        var file = UnitIdentityFile.unitIdentityFile(dir);

        UnitFixture.started(starter(host, () -> file), UnitFixture.offer("build", 2 * UnitFixture.GIB)).unwrap();
        var first = Files.readAllBytes(dir.resolve("t00000000001").resolve("unit.json"));
        var again = UnitFixture.started(starter(host, () -> file), UnitFixture.offer("build", 2 * UnitFixture.GIB));

        assertThat(file.find(StopFixture.TICKET).unwrap()).isEqualTo(Option.some(StopFixture.STARTED));
        assertThat(UnitFixture.causeOf(again)).isInstanceOf(UnitError.AlreadyRecorded.class);
        assertThat(Files.readAllBytes(dir.resolve("t00000000001").resolve("unit.json"))).isEqualTo(first);
        assertThat(host.commands.stream().filter(command -> command.contains(" systemd-run ")).count()).isEqualTo(1);
    }

    @Test
    void anAbsentUnitJsonIsNoneAndAnUnreadableOneIsAFailure(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("t00000000001").resolve("unit.json"));
        Files.createDirectories(dir.resolve("t00000000002"));
        var file = UnitIdentityFile.unitIdentityFile(dir);

        assertThat(file.find(TicketId.fromWire("t00000000002")).unwrap()).isEqualTo(Option.none());
        assertThat(file.find(StopFixture.TICKET).isFailure()).isTrue();
    }

    @Test
    void aUnitThatIsNotLoadedAfterTheStartRecordsNothing() {
        var host = new StopFixture().showing(UnitShowFixture.notFound());

        var result = UnitFixture.started(starter(host, () -> host.identities), UnitFixture.offer("build", 2 * UnitFixture.GIB));

        assertThat(UnitFixture.causeOf(result)).isInstanceOf(UnitError.NotStarted.class);
        assertThat(host.identities.held).isEmpty();
    }
}
