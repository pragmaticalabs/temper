package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V234-R1 item 3: `cancelRequested` is the agent's own record of a cancel it received. The cancel's revoke stops the unit and then
/// fails (the stop's answer is a failure), so the ticket's alarm is raised and the unit stays, ended by that stop (`stopped(SIGTERM)`); the next poll
/// seals it, and the record says cancelRequested(signal). A `cancelRequested` that is hard-coded false fails here by assertion.
class CancelledTicketSealsCancelledTest {
    private static final String STOPPED = UnitShowFixture.shown("inactive", "dead", "signal", "killed", 15);

    @Test
    void aCancelledTicketWhoseRevokeFailedAfterTheStop_sealsAsCancelled(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, STOPPED);
        var stopped = new AtomicBoolean();
        var wiring = new ProductionWiringFixture(state,
                                                 argv -> argv.contains("temper-job-" + SealFixture.TICKET.value())
                                                         ? Result.success(CommandOutput.commandOutput(0, stopped.get() ? STOPPED : UnitShowFixture.running()))
                                                         : host.runner().run(argv),
                                                 host.root());
        var id = SealFixture.TICKET;

        wiring.started(id, host.windows().baseline().unwrap());
        wiring.stop.answer = Causes.cause("reset-failed failed after the stop").result();
        var loop = wiring.loopReplying(ProductionWiringFixture.cancelling(id), ProductionWiringFixture.running(List.of(id)));

        assertThat(loop.pollOnce().isSuccess()).as("the cancel's poll goes on, the failed revoke is the ticket's alarm").isTrue();
        assertThat(wiring.alarms).as("the alarms of the cancel's poll").hasSize(1);
        stopped.set(true);
        wiring.stop.answer = Result.success(Unit.unit());
        assertThat(loop.pollOnce().isSuccess()).as("the next poll").isTrue();

        assertThat(wiring.has(id, BookPaths.SEALED)).as("record.json").isTrue();
        var record = BookStores.MAPPER.readString(Files.readString(wiring.ticket(id).resolve(BookPaths.SEALED)), TicketRecord.class).unwrap();

        assertThat(record.cancelRequested()).as("the record's cancelRequested").isTrue();
    }
}
