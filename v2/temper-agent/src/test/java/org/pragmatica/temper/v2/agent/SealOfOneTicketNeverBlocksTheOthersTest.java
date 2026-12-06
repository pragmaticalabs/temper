package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V234-R1 item 1, per-ticket seal isolation: ticket A (it sorts before B) has a unit whose exit the table cannot read, so its seal
/// fails on every poll; ticket B's unit has ended. The same poll seals B, carries out a cancel of C (an `answer.cancels[]`), and does not
/// fail because of A. A sweep that stops at the first failing ticket, or an extras step that waits for the sweep, fails here by assertion.
class SealOfOneTicketNeverBlocksTheOthersTest {
    private static final TicketId A = TicketId.fromWire("t00000000000");
    private static final TicketId B = SealFixture.TICKET;
    private static final TicketId C = TicketId.fromWire("t00000000003");
    private static final String BOGUS = UnitShowFixture.ended("success", "bogus", 0);

    private final PollReply answer = new PollReply.Answered(new AnswerBody(9, Option.none(), List.of(), List.of(A, B), List.of(), List.of(C), List.of(), Option.none(), Option.none(), List.of()));

    private static CommandRunner aFailsBEnded(SealFixture host) {
        return argv -> argv.contains("temper-job-" + A.value())
                       ? Result.success(CommandOutput.commandOutput(0, BOGUS))
                       : host.runner().run(argv);
    }

    private ProductionWiringFixture wiring(Path root, Path state) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, aFailsBEnded(host), host.root());

        wiring.started(A, host.windows().baseline().unwrap());
        wiring.started(B, host.windows().baseline().unwrap());
        wiring.accepted(C);
        return wiring;
    }

    @Test
    void aTicketWhoseSealFailsEveryPoll_doesNotStopTheNextTicketFromSealing(@TempDir Path root, @TempDir Path state) throws IOException {
        var wiring = wiring(root, state);

        wiring.loopReplying(answer).pollOnce();

        assertThat(wiring.has(B, BookPaths.SEALED)).as("B's record.json").isTrue();
        assertThat(wiring.has(B, BookPaths.DURABLE)).as("B's record.durable").isTrue();
        assertThat(wiring.has(A, BookPaths.SEALED)).as("A's record.json").isFalse();
    }

    @Test
    void aTicketWhoseSealFailsEveryPoll_doesNotHoldBackTheCancelsOfTheSamePoll(@TempDir Path root, @TempDir Path state) throws IOException {
        var wiring = wiring(root, state);

        wiring.loopReplying(answer).pollOnce();

        assertThat(wiring.has(C, BookPaths.ACCEPT)).as("the cancelled job's accept.json").isFalse();
    }

    @Test
    void aTicketWhoseSealFailsEveryPoll_doesNotFailThePoll(@TempDir Path root, @TempDir Path state) throws IOException {
        var wiring = wiring(root, state);

        assertThat(wiring.loopReplying(answer).pollOnce().isSuccess()).as("the poll").isTrue();
    }

    /// PIN (a new behaviour, no red at the base: the alarm sink did not exist): the failure is named for the ticket, and only for that one.
    @Test
    void theFailureIsALocalAlarmThatNamesTheTicketWhoseSealFailed(@TempDir Path root, @TempDir Path state) throws IOException {
        var wiring = wiring(root, state);

        wiring.loopReplying(answer).pollOnce();

        assertThat(wiring.alarms).as("the alarms of the poll").hasSize(1);
        assertThat(wiring.alarms.getFirst().ticket()).as("the ticket the alarm names").isEqualTo(Option.some(A));
    }
}
