package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;

/// The production wiring of `AgentMain` with one seam faked, the process boundary: `systemctl` is a recording runner. The book
/// and the extras of the loop are the ones `AgentMain.assemble` builds (no test-local subclass of either); the poll source and
/// the transport are the fixtures' (what the controller says is the test's input, not the wiring under test).
final class ProductionWiringFixture {
    static final long B = 1L << 30;

    /// Every command the production wiring ran, and the exit it is scripted to answer.
    static final class Runner implements CommandRunner {
        final List<List<String>> calls = new ArrayList<>();
        int exit;
        String output = "";

        @Override
        public Result<CommandOutput> run(List<String> argv) {
            calls.add(argv);
            return success(CommandOutput.commandOutput(exit, output));
        }

        List<String> stopped() {
            return calls.stream()
                        .filter(call -> call.contains("stop"))
                        .map(call -> String.join(" ", call))
                        .toList();
        }
    }

    private final Path dir;
    final Runner runner = new Runner();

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

    PollLoop loopReplying(PollReply reply) {
        var production = AgentMain.assemble(Map.of("TEMPER_AGENT_KEY", EntryFixtures.KEY_VALUE,
                                                   "TEMPER_AGENT_HOST", "h",
                                                   "TEMPER_AGENT_DIR", dir.toString()),
                                            runner).unwrap();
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

    static PollReply retired() {
        return PollReply.retired();
    }
}
