package org.pragmatica.temper.v2.agent;

import org.pragmatica.lang.Option;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.DiskTickets;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.adapter.UnitIdentityFile;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.unit.JobStart;
import org.pragmatica.temper.v2.agent.unit.TicketProbe;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitStarter;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// #414 (the start gate): a job's unit is launched only after its ticket's probe record exists. The probe here is a stub whose `done` the test turns on; the host is the recording one, so
/// "launches no unit" is "the host saw no `systemd-run`", and a start repeated after the probe is done launches exactly once.
class JobStartWaitsForTheProbeTest {
    private static final TicketId ID = StopFixture.TICKET;
    private static final long B = 2 * UnitFixture.GIB;

    /// A probe that is done only when the test says so; it counts the begins it was asked for.
    private static final class Gate implements TicketProbe {
        final List<TicketId> begun = new ArrayList<>();
        boolean done = false;

        @Override
        public Result<Unit> begin(TicketId id) {
            begun.add(id);
            return Result.success(Unit.unit());
        }

        @Override
        public Result<Boolean> done(TicketId id) {
            return Result.success(done);
        }
    }

    private static JobStart over(Path root, StopFixture host, TicketProbe probe) throws IOException {
        var tickets = root.resolve("tickets");
        var base = Path.of("/");
        var files = DiskTickets.diskTickets(HostDirectories.rootedDirectories(base), HostAdapters.rootedFiles(base), tickets.toString());
        var store = BookStores.jsonStore(files);
        var identities = UnitIdentityFile.unitIdentityFile(tickets);
        var argv = UnitArgv.unitArgv(UnitFixture.UID, UnitFixture.SCRIPT).unwrap();
        var starter = UnitStarter.unitStarter(host, StopFixture.MANAGER, argv, identities, IdentityStop.identityStop(host, StopFixture.MANAGER, identities), BookFixture.AGENT_CG, id -> Result.success(Option.none()));
        var offer = UnitFixture.offer("build", B);
        var accept = AcceptRecord.acceptRecord(offer.id(), offer.seq(), B).withSpec(offer.spec());

        Files.createDirectories(tickets.resolve(ID.value()));
        Files.writeString(tickets.resolve(ID.value()).resolve(BookPaths.ACCEPT), BookStores.acceptText(accept).unwrap());
        return JobStart.jobStart(store, identities, starter, new ReadyPreparations(), probe, id -> Result.success(""));
    }

    private static long launches(StopFixture host) {
        return host.commands.stream().filter(command -> command.contains("systemd-run")).count();
    }

    @Test
    void aTicketWhoseProbeIsNotDone_launchesNoUnit_andTheStartAfterTheProbeIsDoneLaunchesExactlyOnce(@TempDir Path root) throws IOException {
        var host = new StopFixture();
        var gate = new Gate();
        var start = over(root, host, gate);

        assertThat(start.start(ID).isSuccess()).isTrue();
        assertThat(start.start(ID).isSuccess()).as("the next poll, the probe still running").isTrue();
        assertThat(host.commands).as("the unit is not launched while the probe is not done").isEmpty();
        assertThat(Files.exists(root.resolve("tickets").resolve(ID.value()).resolve(BookPaths.UNIT))).as("no unit.json").isFalse();
        assertThat(gate.begun).as("every poll asks the probe to begin").containsExactly(ID, ID);

        gate.done = true;

        assertThat(start.start(ID).isSuccess()).isTrue();
        assertThat(start.start(ID).isSuccess()).as("running[] states the id again").isTrue();
        assertThat(launches(host)).as("launched exactly once after the probe is done").isEqualTo(1);
    }
}
