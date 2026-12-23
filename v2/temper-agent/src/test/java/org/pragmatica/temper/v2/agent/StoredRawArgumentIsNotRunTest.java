package org.pragmatica.temper.v2.agent;

import org.pragmatica.lang.Option;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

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

/// temper#556: a stored spec reads whatever submit refuses today, so the agent, the one reader that makes a command line of it,
/// refuses a raw `-Dtest=` argument itself and starts no unit.
class StoredRawArgumentIsNotRunTest {
    private static final int SECONDS = 10;
    private static final long B = 2 * UnitFixture.GIB;

    /// The accept of a ticket as a release that did not yet refuse the argument left it on disk.
    private static void withRawSelector(Path accept) throws IOException {
        var stored = Files.readString(accept).replace("\"verify\"", "\"verify\",\"-Dtest=X\"");

        assertThat(stored).contains("-Dtest=X");
        Files.writeString(accept, stored);
    }

    @Test
    void aStoredRawSelector_isRefusedAtTheStart_andNoUnitIsStarted(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var loop = path.loop(wiring, quiet, new ArrayList<>());

            wiring.grantedFromSha(StartPathFixture.ID);
            withRawSelector(wiring.ticket(StartPathFixture.ID).resolve(BookPaths.ACCEPT));
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.DURABLE), SECONDS)).as("sealed").isTrue();
            var record = StartPathFixture.recordOf(wiring);

            assertThat(StartPathFixture.verdictOf(record)).isEqualTo("REFUSED(agent-failed)");
            assertThat(path.started).as("no unit").isEmpty();
        }
    }

    /// A workspace prepared before the agent was upgraded goes straight to the unit: the launch refuses too.
    @Test
    void aStoredRawSelector_withItsWorkspaceReady_launchesNoUnit(@TempDir Path root) throws IOException {
        var host = new StopFixture();
        var id = StopFixture.TICKET;
        var tickets = root.resolve("tickets");
        var base = Path.of("/");
        var files = DiskTickets.diskTickets(HostDirectories.rootedDirectories(base), HostAdapters.rootedFiles(base), tickets.toString());
        var identities = UnitIdentityFile.unitIdentityFile(tickets);
        var argv = UnitArgv.unitArgv(UnitFixture.UID, UnitFixture.SCRIPT).unwrap();
        var starter = UnitStarter.unitStarter(host, StopFixture.MANAGER, argv, identities, IdentityStop.identityStop(host, StopFixture.MANAGER, identities), BookFixture.AGENT_CG, id -> Result.success(Option.none()));
        var offer = UnitFixture.offer("build", B);
        var accept = tickets.resolve(id.value()).resolve(BookPaths.ACCEPT);

        Files.createDirectories(accept.getParent());
        Files.writeString(accept, BookStores.acceptText(AcceptRecord.acceptRecord(offer.id(), offer.seq(), B).withSpec(offer.spec())).unwrap());
        withRawSelector(accept);
        var start = JobStart.jobStart(BookStores.jsonStore(files), identities, starter, new ReadyPreparations(), new DoneProbe(), id -> Result.success(""));

        start.start(id);

        assertThat(host.commands).as("no unit").noneMatch(command -> command.contains("systemd-run"));
    }

    private static final class DoneProbe implements TicketProbe {
        @Override
        public Result<Unit> begin(TicketId id) {
            return Result.success(Unit.unit());
        }

        @Override
        public Result<Boolean> done(TicketId id) {
            return Result.success(true);
        }
    }
}
