package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.ImageGate;
import org.pragmatica.temper.v2.agent.adapter.HostBook;
import org.pragmatica.temper.v2.agent.adapter.Refusals;
import org.pragmatica.temper.v2.agent.adapter.Overbooking;
import org.pragmatica.temper.v2.agent.adapter.Unknowns;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.adapter.BookWriter;
import org.pragmatica.temper.v2.agent.adapter.HostClock;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.window.WindowSample;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;

/// C-POLL-ISOLATE: every per-ticket step of a poll (accept, start, revoke, cancel, seal, release) yields that ticket's named outcome and the poll
/// goes on. In each test ticket A (it sorts first) fails permanently in that step and ticket B succeeds in the SAME poll; A is named (a refusal
/// for accept, a local alarm otherwise) and B's outcome is on the disk. A step that short-circuits on A's failure fails here by assertion. The
/// start tests need the accept's spec (`JobStart` refuses a ticket with none: `NoSpec`), so both tickets are granted with one. The
/// failure of A is a read-only ticket directory (the writes into it are refused by the file system), so it is A's alone.
class PollStepsIsolateATicketTest {
    private static final TicketId A = TicketId.fromWire("t00000000000");
    private static final TicketId B = SealFixture.TICKET;
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    private static void readOnly(Path dir) throws IOException {
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-xr-xr-x"));
    }

    private static void writable(Path dir) throws IOException {
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    /// The baseline granted now: the run deadline of the grant has not passed, so the seal sweep leaves the unstarted ticket alone (a ticket past its
    /// deadline is sealed `start-failed`, `UnstartedTicketReachesATerminalRecordTest`) and A's only alarm is its start's.
    private static WindowSample now(WindowSample baseline) {
        return WindowSample.windowSample(UtcInstant.utcInstant(Instant.now()).unwrap(), baseline.vmstat(), baseline.roots(), baseline.queueOomLocal(), baseline.docker(), baseline.beside());
    }

    private static PollReply answer(List<TicketId> running, List<TicketId> revoked, List<TicketId> cancels) {
        return new PollReply.Answered(new AnswerBody(9, Option.none(), List.of(), running, revoked, cancels, List.of(), Option.none(), Option.none(), List.of()));
    }

    private static <T> T guarded(Path dir, Supplier<T> run) throws IOException {
        try {
            return run.get();
        } finally {
            writable(dir);
        }
    }

    @Test
    void accept_aFailingWriteOfOneOffer_isThatOffersRefusal_andTheNextOfferIsAccepted(@TempDir Path root) {
        var writer = new FailingAcceptWriter(A);
        var refusals = Refusals.refusals(_ -> {});
        var book = HostBook.hostBook(WiredFixture.quiet(root).files(), BookStores.jsonStore(FakeTickets.empty()), BookFixture.AGENT_CG, WiredFixture.PLENTY,
                                     WiredFixture.terms(), writer, refusals, Unknowns.unknowns(), Overbooking.overbooking(HostClock.system()), alarm -> {}, ImageGate.unguarded());
        var calls = new EntryFixtures.Calls();
        var reply = new PollReply.Answered(EntryFixtures.answer(Option.none(), List.of(BookFixture.offer(A.value(), BookFixture.GIB), BookFixture.offer(B.value(), BookFixture.GIB)), List.of(), List.of()));
        var loop = PollLoop.pollLoop(EntryFixtures.source(calls), EntryFixtures.answering(calls, reply), book, EntryFixtures.extras(calls),
                                     new EntryFixtures.MemoryEpochs(calls, 4), FaultHook.none());

        assertThat(loop.pollOnce().isSuccess()).as("the poll").isTrue();
        assertThat(writer.accepted.stream().map(AcceptRecord::id).toList()).as("the offers accepted").containsExactly(B);
        assertThat(refusals.listed().stream().map(listed -> listed.id()).toList()).as("the ids refused").containsExactly(A);
    }

    @Test
    void start_aUnitThatCannotBeRecorded_isThatTicketsAlarm_andTheNextTicketStarts(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, new StopFixture(), host.root());

        wiring.grantedWithDeadline(A, now(host.windows().baseline().unwrap()), 3600);
        wiring.grantedWithDeadline(B, now(host.windows().baseline().unwrap()), 3600);
        readOnly(wiring.ticket(A));
        var polled = guarded(wiring.ticket(A), () -> wiring.loopReplying(answer(List.of(A, B), List.of(), List.of())).pollOnce());

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(wiring.has(B, BookPaths.UNIT)).as("B's unit.json").isTrue();
        assertThat(wiring.alarms.stream().map(alarm -> alarm.step() + " " + alarm.ticket().unwrap().value()).toList()).as("the (step, ticket) alarms").containsExactly("start " + A.value());
    }

    @Test
    void revoke_aGrantThatCannotBeDeleted_isThatTicketsAlarm_andTheNextTicketIsRevoked(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, ENDED);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());

        wiring.granted(A, host.windows().baseline().unwrap());
        wiring.granted(B, host.windows().baseline().unwrap());
        readOnly(wiring.ticket(A));
        var polled = guarded(wiring.ticket(A), () -> wiring.loopReplying(answer(List.of(), List.of(A, B), List.of())).pollOnce());

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(wiring.has(B, BookPaths.ACCEPT)).as("B's accept.json").isFalse();
        assertThat(wiring.alarms.stream().map(alarm -> alarm.step() + " " + alarm.ticket().unwrap().value()).toList()).as("the (step, ticket) alarms").containsExactly("revoke " + A.value());
    }

    @Test
    void cancel_aCancelThatCannotBeCarriedOut_isThatTicketsAlarm_andTheNextTicketIsCancelled(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, ENDED);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());

        wiring.granted(A, host.windows().baseline().unwrap());
        wiring.granted(B, host.windows().baseline().unwrap());
        readOnly(wiring.ticket(A));
        var polled = guarded(wiring.ticket(A), () -> wiring.loopReplying(answer(List.of(), List.of(), List.of(A, B))).pollOnce());

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(wiring.has(B, BookPaths.ACCEPT)).as("B's accept.json").isFalse();
        assertThat(wiring.alarms.stream().map(alarm -> alarm.step() + " " + alarm.ticket().unwrap().value()).toList()).as("the (step, ticket) alarms").containsExactly("cancel " + A.value());
    }

    /// PIN (the release of a sealed ticket is inside the sweep's per-ticket step, isolated in C-V234-R1; red at 55c002d85 by the same sweep).
    @Test
    void release_aStopThatFailsAfterTheRecordIsDurable_isThatTicketsAlarm_andTheNextTicketIsSealed(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, ENDED);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());

        wiring.started(A, host.windows().baseline().unwrap());
        wiring.started(B, host.windows().baseline().unwrap());
        wiring.stop.failing.add(A);
        var polled = wiring.loopReplying(answer(List.of(A, B), List.of(), List.of())).pollOnce();

        assertThat(polled.isSuccess()).as("the poll").isTrue();
        assertThat(wiring.has(B, BookPaths.DURABLE)).as("B's record.durable").isTrue();
        assertThat(wiring.alarms.stream().map(alarm -> alarm.ticket()).toList()).as("the tickets named").contains(Option.some(A)).doesNotContain(Option.some(B));
    }

    /// A writer that fails the accept of one ticket and records the others.
    private static final class FailingAcceptWriter implements BookWriter {
        final List<AcceptRecord> accepted = new ArrayList<>();
        private final TicketId failing;

        FailingAcceptWriter(TicketId failing) {
            this.failing = failing;
        }

        @Override
        public Result<Unit> accept(AcceptRecord record) {
            return record.id().equals(failing)
                   ? Causes.cause("The accept.json of " + record.id().value() + " cannot be written").result()
                   : recorded(record);
        }

        private Result<Unit> recorded(AcceptRecord record) {
            accepted.add(record);
            return success(unit());
        }

        @Override
        public Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq) {
            return success(Option.none());
        }

        @Override
        public Result<Unit> start(TicketId id) {
            return success(unit());
        }

        @Override
        public Result<Unit> revoke(TicketId id) {
            return success(unit());
        }

        @Override
        public Result<Unit> discardOlderThan(long epoch) {
            return success(unit());
        }

        @Override
        public Result<Unit> retire() {
            return success(unit());
        }

        @Override
        public Result<Unit> sealEnded(long epoch) {
            return success(unit());
        }
    }
}
