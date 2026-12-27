package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.entry.AnswerExtras;
import org.pragmatica.temper.v2.agent.entry.EpochStore;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.FaultPoint;
import org.pragmatica.temper.v2.agent.entry.JobBook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.agent.entry.PollSource;
import org.pragmatica.temper.v2.agent.entry.PollTransport;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;

/// The fakes of the agent's entry point: every seam the loop calls is a recording stub on one shared call list, so a test reads
/// the order in which the loop used the seams (IB1's order is the thing under test).
final class EntryFixtures {
    static final TicketId ID = TicketId.ticketId("t00000000001").unwrap();
    static final TicketId OTHER = TicketId.ticketId("t00000000002").unwrap();
    static final String KEY_VALUE = "k-not-for-logs-7f3a91";

    /// Thrown by a halting hook: stands for the kill, so the flow stops exactly where the agent would have died.
    static final class Halted extends RuntimeException {
        final FaultPoint point;

        Halted(FaultPoint point) {
            super("halted at " + point.text());
            this.point = point;
        }
    }

    private EntryFixtures() {}

    static PollBody poll(long epoch) {
        return new PollBody(epoch, "agent-1", "sha256:terms", 8L << 30, 4L << 30, 0, 1L << 30, 0,
                            PollBody.Partitions.partitions(1, 2, 3), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    static Spec spec() {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", "0123456789abcdef0123456789abcdef01234567", "build", List.of("verify"),
                                          List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host", Option.none()),
                          64L << 30)
                   .unwrap();
    }

    static AnswerBody.Offer offer(TicketId id, long seq) {
        return AnswerBody.Offer.offer(id, seq, spec(), 600, UtcInstant.utcInstant("2026-12-02T10:00:00Z").unwrap(), "sha256:src");
    }

    static AnswerBody answer(Option<Long> epoch, List<AnswerBody.Offer> offers, List<TicketId> running, List<TicketId> revoked) {
        return new AnswerBody(9, epoch, offers, running, revoked, List.of(), List.of(), Option.none(), Option.none(), List.of());
    }

    /// Everything the loop did to its seams, in order.
    static final class Calls {
        final List<String> list = new ArrayList<>();

        void add(String call) {
            list.add(call);
        }
    }

    static class RecordingBook implements JobBook {
        private final Calls calls;
        private final List<TicketId> withAccept;

        RecordingBook(Calls calls, List<TicketId> withAccept) {
            this.calls = calls;
            this.withAccept = withAccept;
        }

        /// Not recorded: `OverbookedHostTest` pins it through the production book, so the call lists of the loop's order stay as they were.
        @Override
        public Unit overbook(Option<Integer> percent) {
            return unit();
        }

        /// Not recorded, as `overbook`: `SmallSlotHostTest` pins it through the production book.
        @Override
        public Unit smallSlot(Option<Boolean> stated) {
            return unit();
        }

        /// Not recorded either: `MemoryLimitHostTest` pins it through the production book.
        @Override
        public Unit memoryLimit(Option<Long> bytes) {
            return unit();
        }

        @Override
        public Result<Unit> accept(AnswerBody.Offer offer) {
            calls.add("accept:" + offer.id().value());
            return success(unit());
        }

        @Override
        public Result<Option<TicketId>> grant(TicketId id, long epoch, long answerSeq) {
            calls.add("grant:" + id.value() + "@" + epoch + "/" + answerSeq);
            return success(withAccept.contains(id) ? Option.some(id) : Option.none());
        }

        @Override
        public Result<Unit> start(TicketId id) {
            calls.add("start:" + id.value());
            return success(unit());
        }

        @Override
        public Result<Unit> revoke(TicketId id) {
            calls.add("revoke:" + id.value());
            return success(unit());
        }

        @Override
        public Result<Unit> discardOlderThan(long epoch) {
            calls.add("discard-older:" + epoch);
            return success(unit());
        }

        @Override
        public Result<Unit> retire() {
            calls.add("retire");
            return success(unit());
        }

        /// Not recorded: the seal sweep and the unknown ids are pinned by their own tests, so the call lists of the loop's order stay as they were.
        @Override
        public Result<Unit> sealEnded(long epoch) {
            return success(unit());
        }

        @Override
        public Result<Unit> reconcile(List<TicketId> running) {
            return success(unit());
        }
    }

    static final class MemoryEpochs implements EpochStore {
        private final Calls calls;
        long value;

        MemoryEpochs(Calls calls, long value) {
            this.calls = calls;
            this.value = value;
        }

        @Override
        public Result<Long> read() {
            return success(value);
        }

        @Override
        public Result<Unit> write(long epoch) {
            calls.add("epoch:" + epoch);
            value = epoch;
            return success(unit());
        }
    }

    static PollSource source(Calls calls) {
        return epoch -> {
            calls.add("snapshot@" + epoch);
            return success(poll(epoch));
        };
    }

    static PollTransport answering(Calls calls, PollReply reply) {
        return body -> {
            calls.add("exchange@" + body.epoch());
            return success(reply);
        };
    }

    static AnswerExtras extras(Calls calls) {
        return answer -> {
            calls.add("extras");
            return success(unit());
        };
    }

    /// Records every point the loop asks about, then lets the inner hook decide.
    static FaultHook recording(Calls calls, FaultHook inner) {
        return point -> {
            calls.add("hook:" + point.text());
            return inner.reached(point);
        };
    }

    /// The kill: stops the flow by throwing at the selected point.
    static FaultHook haltingAt(Calls calls, FaultPoint selected) {
        return recording(calls, FaultHook.selected(selected, point -> {
            throw new Halted(point);
        }));
    }

    static FaultHook recordingOnly(Calls calls) {
        return recording(calls, FaultHook.none());
    }

    static PollLoop loop(Calls calls, long epoch, List<TicketId> withAccept, PollReply reply, FaultHook hooks) {
        return PollLoop.pollLoop(source(calls), answering(calls, reply), new RecordingBook(calls, withAccept), extras(calls),
                                 new MemoryEpochs(calls, epoch), hooks);
    }
}
