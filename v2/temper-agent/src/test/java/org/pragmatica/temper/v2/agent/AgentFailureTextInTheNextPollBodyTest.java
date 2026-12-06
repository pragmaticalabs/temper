package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// C-POLL-ISOLATE-A (2): the agent's failure text for a ticket's step reaches the controller in `localAlarms` of the NEXT poll body, naming the
/// ticket (no wire cause field), and the list is bounded at the source: at most 16 entries of at most 200 characters. Driven through the production
/// book and the production poll source, and read from the poll body only. A source that sends no failure text, or an unbounded list, fails here by
/// assertion.
class AgentFailureTextInTheNextPollBodyTest {
    private static final TicketId A = TicketId.fromWire("t00000000000");
    private static final TicketId B = SealFixture.TICKET;

    private static void readOnly(Path dir) throws IOException {
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-xr-xr-x"));
    }

    private static void writable(Path dir) throws IOException {
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    @Test
    void aRevokeThatFailsForATicket_isInTheNextPollsLocalAlarms_namingTheTicket(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());
        var sent = new ArrayList<PollBody>();

        wiring.granted(A, host.windows().baseline().unwrap());
        readOnly(wiring.ticket(A));
        try {
            var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.revoking(A), ProductionWiringFixture.running(List.of()));

            loop.pollOnce();
            loop.pollOnce();
        } finally {
            writable(wiring.ticket(A));
        }

        assertThat(sent).hasSize(2);
        assertThat(sent.getFirst().localAlarms()).as("the first poll, before any failure").isEmpty();
        assertThat(sent.getLast().localAlarms()).as("the next poll").hasSize(1).first().asString().contains(A.value()).contains("revoke");
    }

    @Test
    void aSealThatFailsForATicket_isInTheNextPollsLocalAlarms_namingTheTicket(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var bogus = UnitShowFixture.ended("success", "bogus", 0);
        var wiring = new ProductionWiringFixture(state,
                                                 argv -> argv.contains("temper-job-" + A.value())
                                                         ? Result.success(CommandOutput.commandOutput(0, bogus))
                                                         : host.runner().run(argv),
                                                 host.root());
        var sent = new ArrayList<PollBody>();

        wiring.started(A, host.windows().baseline().unwrap());
        wiring.started(B, host.windows().baseline().unwrap());
        var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.running(List.of(A, B)), ProductionWiringFixture.running(List.of(A, B)));

        loop.pollOnce();
        loop.pollOnce();

        assertThat(sent.getLast().localAlarms()).as("the next poll").hasSize(1).first().asString().contains(A.value()).contains("seal");
    }

    @Test
    void theFailureTexts_areBoundedInCountAndWidth(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());
        var sent = new ArrayList<PollBody>();
        var ids = new ArrayList<TicketId>();

        for (var number = 0; number < 30; number++) {
            var id = TicketId.fromWire("t0000000%04d".formatted(number));

            ids.add(id);
            wiring.granted(id, host.windows().baseline().unwrap());
            readOnly(wiring.ticket(id));
        }
        try {
            var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.revoking(ids), ProductionWiringFixture.running(List.of()));

            loop.pollOnce();
            loop.pollOnce();
        } finally {
            for (var id : ids) {
                writable(wiring.ticket(id));
            }
        }

        var alarms = sent.getLast().localAlarms();

        assertThat(alarms).as("the entries of the next poll").hasSize(16);
        assertThat(alarms).allSatisfy(text -> assertThat(text.length()).isLessThanOrEqualTo(200));
    }
}
