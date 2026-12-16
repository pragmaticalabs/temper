package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #329: every ticket reaches a terminal state in bounded time. One arm per cell of the table (state x cancel / failed exit / cgroup gone / deadline); each arm drives the production
/// wiring for at most `POLLS` polls and asserts the terminal state (a durable record with its verdict, or the `unknown[]` the controller seals). The cells the controller alone drives
/// (WAITING, OFFERED) are `CancelWhileOfferedNeverRunsCoreTest` and `OfferExpiresAtAnyPollCoreTest`; the controller's half of the accepted and granted cancel is
/// `CancelledRowReportedUnknownSealsCancelledCoreTest`; granted-without-unit x deadline is `UnstartedTicketReachesATerminalRecordTest`, x failed exit is `PrepareDiesWithItsTicketTest` and `PrepareExits`.
class TicketTerminalTableTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final int POLLS = 4;
    private static final String FAILED_RC5 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 5);
    private static final String TIMED_OUT = UnitShowFixture.shown("failed", "failed", "timeout", "killed", 15);
    private static final String STOPPED = UnitShowFixture.shown("inactive", "dead", "signal", "killed", 15);

    interface Arm {
        void run(Path root, Path state) throws Exception;
    }

    record Cell(String name, Arm arm) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Cell> cells() {
        return Stream.of(new Cell("accepted x cancel", TicketTerminalTableTest::acceptedCancel),
                         new Cell("accepted x deadline", TicketTerminalTableTest::acceptedDeadline),
                         new Cell("granted-without-unit x cancel", TicketTerminalTableTest::grantedCancel),
                         new Cell("RUNNING x cancel", TicketTerminalTableTest::runningCancel),
                         new Cell("RUNNING x deadline", TicketTerminalTableTest::runningDeadline),
                         new Cell("sealing x failed exit", TicketTerminalTableTest::sealingFailedExit),
                         new Cell("sealing x cgroup gone", TicketTerminalTableTest::sealingCgroupGone),
                         new Cell("sealing x cancel", TicketTerminalTableTest::sealingCancel));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cells")
    void theCell_reachesATerminalStateWithinThePolls(Cell cell, @TempDir Path root, @TempDir Path state) throws Exception {
        cell.arm().run(root, state);
    }

    private static TicketRecord recordOf(ProductionWiringFixture wiring) throws Exception {
        return BookStores.MAPPER.readString(Files.readString(wiring.ticket(ID).resolve(BookPaths.SEALED), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    private static void pollUntilDurable(ProductionWiringFixture wiring) {
        var loop = wiring.loopReplying(ProductionWiringFixture.running(List.of(ID)));

        for (int poll = 0; poll < POLLS && !wiring.has(ID, BookPaths.DURABLE); poll++) {
            loop.pollOnce();
        }
        assertThat(wiring.has(ID, BookPaths.DURABLE)).as("record.durable within " + POLLS + " polls").isTrue();
    }

    private static void unknownWithinThePolls(ProductionWiringFixture wiring, Path hostRoot) throws Exception {
        var sent = new ArrayList<PollBody>();
        var loop = wiring.loopSending(WiredFixture.quiet(hostRoot),
                                      sent,
                                      List.of(ProductionWiringFixture.running(List.of(ID)),
                                              ProductionWiringFixture.running(List.of(ID)),
                                              ProductionWiringFixture.running(List.of(ID))));

        for (int poll = 0; poll < 3; poll++) {
            loop.pollOnce();
        }
        assertThat(sent.getLast().unknown()).as("unknown[] of the poll after the cancel: the controller seals the cancelled row").containsExactly(ID);
    }

    private static void acceptedCancel(Path root, Path state) throws Exception {
        var wiring = new ProductionWiringFixture(state);

        wiring.accepted(ID);
        wiring.loopReplying(ProductionWiringFixture.cancelling(ID)).pollOnce();

        unknownWithinThePolls(wiring, root);
    }

    private static void grantedCancel(Path root, Path state) throws Exception {
        var wiring = new ProductionWiringFixture(state);

        wiring.running(ID);
        wiring.loopReplying(ProductionWiringFixture.cancelling(ID)).pollOnce();

        unknownWithinThePolls(wiring, root);
    }

    /// #329 (v331 F1+F3): the deadline of an accepted ticket with no grant is the controller's, from the `since` of its row (a stored time, durable across
    /// restarts of either side); the agent keeps no count of its own, so it seals nothing here, however long it waits.
    private static void acceptedDeadline(Path root, Path state) throws Exception {
        var host = SealFixture.of(root, FAILED_RC5);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());
        var quiet = wiring.loopReplying(ProductionWiringFixture.running(List.of()));

        wiring.acceptedWithDeadline(ID, 1);
        quiet.pollOnce();
        Thread.sleep(1200);
        quiet.pollOnce();

        assertThat(wiring.has(ID, BookPaths.SEALED)).as("past its run deadline the agent still seals nothing: the controller row's since bounds it").isFalse();
    }

    private static void runningCancel(Path root, Path state) throws Exception {
        var host = SealFixture.of(root, FAILED_RC5);
        var stopped = new AtomicBoolean();
        var wiring = new ProductionWiringFixture(state,
                                                 argv -> argv.contains("temper-job-" + ID.value())
                                                         ? Result.success(CommandOutput.commandOutput(0, stopped.get() ? STOPPED : UnitShowFixture.running()))
                                                         : host.runner().run(argv),
                                                 host.root());

        wiring.started(ID, host.windows().baseline().unwrap());
        wiring.loopReplying(ProductionWiringFixture.running(List.of(ID))).pollOnce();
        wiring.loopReplying(ProductionWiringFixture.cancelling(ID)).pollOnce();
        stopped.set(true);
        pollUntilDurable(wiring);

        assertThat(VerdictRules.verdict(recordOf(wiring)).unwrap()).isEqualTo(Verdict.Cancelled.cancelled());
    }

    private static void runningDeadline(Path root, Path state) throws Exception {
        var host = SealFixture.of(root, TIMED_OUT).ownGone();
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());

        wiring.started(ID, host.windows().baseline().unwrap());
        pollUntilDurable(wiring);

        assertThat(VerdictRules.verdict(recordOf(wiring)).unwrap()).isEqualTo(Verdict.Failed.failed(FailureKind.TIMEOUT));
    }

    private static void sealingFailedExit(Path root, Path state) throws Exception {
        var host = SealFixture.of(root, FAILED_RC5);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());

        wiring.started(ID, host.windows().baseline().unwrap());
        ReportFixture.text(wiring.state().resolve("out").resolve(ID.value()).resolve("own-memory.events"), SealedRealRun.QUIET_COPY);
        pollUntilDurable(wiring);

        var record = recordOf(wiring);
        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(5));
        assertThat(record.window()).isEqualTo(WindowKills.NONE);
        assertThat(VerdictRules.verdict(record).unwrap()).isInstanceOf(Verdict.Failed.class);
    }

    private static void sealingCgroupGone(Path root, Path state) throws Exception {
        var host = SealFixture.of(root, FAILED_RC5).ownGone();
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());

        wiring.started(ID, host.windows().baseline().unwrap());
        pollUntilDurable(wiring);

        var record = recordOf(wiring);
        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(5));
        assertThat(record.rc()).isEqualTo(org.pragmatica.lang.Option.some(5));
        assertThat(record.window()).as("unreadable, never none").isEqualTo(WindowKills.UNREADABLE);
        assertThat(record.cause().or("")).as("the cause is in the record").contains("memory.events");
        assertThat(VerdictRules.verdict(record).unwrap()).isInstanceOf(Verdict.Failed.class);
        assertThat(wiring.stop.stopped).as("the unit is released after its record").containsExactly(ID);
    }

    private static void sealingCancel(Path root, Path state) throws Exception {
        var host = SealFixture.of(root, FAILED_RC5).ownGone();
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());

        wiring.started(ID, host.windows().baseline().unwrap());
        wiring.loopReplying(ProductionWiringFixture.cancelling(ID)).pollOnce();
        pollUntilDurable(wiring);

        assertThat(recordOf(wiring).exit()).as("the job had ended by itself: it is sealed as what it was").isEqualTo(Exit.Exited.exited(5));
    }
}
