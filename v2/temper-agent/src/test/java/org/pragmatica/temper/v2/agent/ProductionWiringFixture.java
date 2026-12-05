package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;

/// The production wiring of `AgentMain` with one seam swapped, the unit stop: it is a recording stop, because the production one
/// fails until WP8's identity-checked stop (`AgentMain.assemble(env)`). The book and the extras of the loop are the ones
/// `AgentMain.assemble` builds (no test-local subclass of either); the poll source and the transport are the fixtures' (what the
/// controller says is the test's input, not the wiring under test).
final class ProductionWiringFixture {
    static final long B = 1L << 30;

    /// Every unit the production wiring stopped, and what the stop is scripted to answer.
    static final class Stop implements UnitStop {
        final List<TicketId> stopped = new ArrayList<>();
        Result<Unit> answer = success(unit());

        @Override
        public Result<Unit> stop(TicketId id) {
            stopped.add(id);
            return answer;
        }
    }

    private final Path dir;
    final Stop stop = new Stop();

    ProductionWiringFixture(Path dir) {
        this.dir = dir;
    }

    Path ticket(TicketId id) {
        return dir.resolve("tickets").resolve(id.value());
    }

    void accepted(TicketId id) throws IOException {
        Files.createDirectories(ticket(id));
        Files.writeString(ticket(id).resolve(BookPaths.ACCEPT), BookStores.acceptText(AcceptRecord.acceptRecord(id, 7, B)).unwrap());
    }

    void running(TicketId id) throws IOException {
        accepted(id);
        Files.writeString(ticket(id).resolve(BookPaths.GRANT), "{\"epoch\":1,\"answer_seq\":3,\"b\":" + B + "}");
    }

    boolean has(TicketId id, String file) {
        return Files.exists(ticket(id).resolve(file));
    }

    /// The loop over the production wiring with the recording stop.
    PollLoop loopReplying(PollReply reply) {
        return over(AgentMain.assemble(environment(), stop).unwrap(), reply);
    }

    /// The loop over the production wiring as `main` builds it: the unit stop is the production one.
    PollLoop productionLoopReplying(PollReply reply) {
        return over(AgentMain.assemble(environment()).unwrap(), reply);
    }

    private Map<String, String> environment() {
        return Map.of("TEMPER_AGENT_KEY", EntryFixtures.KEY_VALUE, "TEMPER_AGENT_HOST", "h", "TEMPER_AGENT_DIR", dir.toString());
    }

    /// The loop over the production wiring that answers `first`, then `next`, one per poll.
    PollLoop loopReplying(PollReply first, PollReply next) {
        var replies = new ArrayDeque<>(List.of(first, next));
        var production = AgentMain.assemble(environment(), stop).unwrap();
        var calls = new EntryFixtures.Calls();

        return PollLoop.pollLoop(EntryFixtures.source(calls),
                                 body -> success(replies.remove()),
                                 production.book(),
                                 production.extras(),
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 FaultHook.none());
    }

    private static PollLoop over(PollLoop production, PollReply reply) {
        var calls = new EntryFixtures.Calls();

        return PollLoop.pollLoop(EntryFixtures.source(calls),
                                 EntryFixtures.answering(calls, reply),
                                 production.book(),
                                 production.extras(),
                                 new EntryFixtures.MemoryEpochs(calls, 4),
                                 FaultHook.none());
    }

    static PollReply revoking(TicketId id) {
        return new PollReply.Answered(EntryFixtures.answer(Option.none(), List.of(), List.of(), List.of(id)));
    }

    /// An answer whose only statement is `cancels[]`.
    static PollReply cancelling(TicketId id) {
        return stating(List.of(id), List.of(), Option.none(), Option.none(), List.of());
    }

    /// An answer that states only the extras the poll does not carry out yet (`acks[]`, `H_ctl_override`, `desired_agent`, `alarms`),
    /// or `cancels[]` (a revoke).
    static PollReply stating(List<TicketId> cancels,
                             List<TicketId> acks,
                             Option<Long> hCtlOverride,
                             Option<AnswerBody.DesiredAgent> desiredAgent,
                             List<String> alarms) {
        return new PollReply.Answered(new AnswerBody(9, Option.none(), List.of(), List.of(), List.of(), cancels, acks, hCtlOverride, desiredAgent, alarms));
    }

    /// An answer that carries the epoch `epoch` and states nothing else: the agent that owns none adopts it.
    static PollReply adopting(long epoch) {
        return new PollReply.Answered(EntryFixtures.answer(Option.some(epoch), List.of(), List.of(), List.of()));
    }

    static PollReply retired() {
        return PollReply.retired();
    }
}
