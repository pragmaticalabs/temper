package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// A4 through the real accept path (C-SSTART-RATCHET): the production writer, source step, fetch (over a loopback controller), refusals and unit start of
/// `AgentMain`'s composition; only the admission's terms, files and disk are the AD3 fixture's, and git and `systemd-run` are scripted. An offer whose
/// source fails is listed under `refused[]` with the reason of its `SourceError`, writes no `accept.json` and starts no unit (`running[]` of the next poll
/// finds nothing to grant); a good source is accepted, its workspace is made at `<state>/ws/<id>`, and the unit starts with `WorkingDirectory` there.
class AnOfferIsAcceptedOnlyOverAPreparedWorkspaceTest {
    private static final TicketId ID = StopFixture.TICKET;
    private static final String HEAD = "a".repeat(40);

    /// A loopback controller that serves source bundles by sha256: `bytes` by name, any other name is `404`.
    private static final class Controller implements AutoCloseable {
        final Map<String, byte[]> bundles = new ConcurrentHashMap<>();
        private final HttpServer server;

        Controller() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/agent/v1/sources/", exchange -> {
                var name = exchange.getRequestURI().getPath().substring("/agent/v1/sources/".length());
                var body = bundles.get(name);

                if (body == null) {
                    exchange.sendResponseHeaders(404, -1);
                } else {
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
                exchange.close();
            });
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    /// The host's commands: git answers the bundle's head and the checked-out head as scripted, every other git call succeeds; the rest is `StopFixture`'s.
    private static final class Host implements org.pragmatica.temper.v2.agent.seam.CommandRunner {
        final StopFixture units = new StopFixture();
        final List<String> git = new ArrayList<>();
        private final String bundleHead;

        Host(String bundleHead) {
            this.bundleHead = bundleHead;
        }

        @Override
        public Result<CommandOutput> run(List<String> argv) {
            var line = String.join(" ", argv);

            if (!argv.contains("git")) {
                return units.run(argv);
            }
            git.add(line);
            return Result.success(CommandOutput.commandOutput(0,
                                                              line.contains(" list-heads ")
                                                              ? bundleHead + " HEAD\n"
                                                              : line.contains(" rev-parse ")
                                                                ? HEAD + "\n"
                                                                : ""));
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static Offer offerOf(String source) {
        var offer = BookFixture.offer(ID.value(), BookFixture.GIB);

        return Offer.offer(offer.id(), offer.seq(), offer.spec(), offer.budget(), offer.deadline(), source);
    }

    /// Two polls over the production composition: the first offers, the second states the id as running (the grant is written between them, as the book does it).
    private record Outcome(List<String> refused, boolean accepted, List<String> unitStarts, List<String> git, Path workspace) {}

    private static Outcome polled(Path root, Path state, Path hostRoot, Controller controller, Host host, Offer offer) throws IOException {
        var scripted = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, host, scripted.root(), controller.url());
        var book = wiring.acceptingBook(WiredFixture.quiet(hostRoot));
        var offers = new PollReplyHolder(offer);
        var loop = wiring.loopOver(book, offers.offering(), ProductionWiringFixture.running(List.of(ID)));

        loop.pollOnce().unwrap();
        if (wiring.has(ID, BookPaths.ACCEPT)) {
            wiring.grant(ID);
        }
        loop.pollOnce().unwrap();
        return new Outcome(book.refusals().listed().stream().map(listed -> listed.id().value() + " " + listed.reason()).toList(),
                           wiring.has(ID, BookPaths.ACCEPT),
                           host.units.commands.stream().filter(command -> command.contains("systemd-run")).toList(),
                           host.git,
                           wiring.state().resolve("ws").resolve(ID.value()));
    }

    private record PollReplyHolder(Offer offer) {
        org.pragmatica.temper.v2.agent.entry.PollReply offering() {
            return new org.pragmatica.temper.v2.agent.entry.PollReply.Answered(EntryFixtures.answer(Option.none(), List.of(offer), List.of(), List.of()));
        }
    }

    private void refusedAs(String reason, Outcome outcome) {
        assertThat(outcome.refused()).as("refused[]").containsExactly(ID.value() + " " + reason);
        assertThat(outcome.accepted()).as("accept.json").isFalse();
        assertThat(outcome.unitStarts()).as("systemd-run calls").isEmpty();
        assertThat(outcome.git().stream().filter(line -> line.contains(" worktree add ")).toList()).as("worktree add calls").isEmpty();
    }

    @Test
    void aBundleThatDoesNotHashToItsName_isRefused_noAcceptIsWritten_andNoUnitStarts(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        try (var controller = new Controller()) {
            var name = sha256("the bundle".getBytes(StandardCharsets.UTF_8));

            controller.bundles.put(name, "another bundle".getBytes(StandardCharsets.UTF_8));
            refusedAs("bundle-hash-mismatch", polled(root, state, hostRoot, controller, new Host(HEAD), offerOf(name)));
        }
    }

    @Test
    void aBundleTheControllerDoesNotHold_isRefused_noAcceptIsWritten_andNoUnitStarts(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        try (var controller = new Controller()) {
            refusedAs("bundle-not-fetched", polled(root, state, hostRoot, controller, new Host(HEAD), offerOf("b".repeat(64))));
        }
    }

    @Test
    void aBundleWhoseHeadIsNotTheSubmittedSha_isRefused_noAcceptIsWritten_andNoUnitStarts(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        try (var controller = new Controller()) {
            var bytes = "a bundle".getBytes(StandardCharsets.UTF_8);

            controller.bundles.put(sha256(bytes), bytes);
            refusedAs("head-mismatch", polled(root, state, hostRoot, controller, new Host("c".repeat(40)), offerOf(sha256(bytes))));
        }
    }

    @Test
    void aBundleAboveTheCap_isRefused_noAcceptIsWritten_andNoUnitStarts(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        try (var controller = new Controller()) {
            var bytes = new byte[(int) (64L << 20) + 1];

            controller.bundles.put(sha256(bytes), bytes);
            refusedAs("bundle-too-large", polled(root, state, hostRoot, controller, new Host(HEAD), offerOf(sha256(bytes))));
        }
    }

    @Test
    void aGoodSource_isAccepted_itsWorkspaceIsMadeUnderTheState_andTheUnitStartsInIt(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws Exception {
        try (var controller = new Controller()) {
            var bytes = "a good bundle".getBytes(StandardCharsets.UTF_8);

            controller.bundles.put(sha256(bytes), bytes);
            var host = new Host(HEAD);
            var outcome = polled(root, state, hostRoot, controller, host, offerOf(sha256(bytes)));

            assertThat(outcome.refused()).as("refused[]").isEmpty();
            assertThat(outcome.accepted()).as("accept.json").isTrue();
            assertThat(outcome.git().stream().filter(line -> line.contains(" worktree add --detach " + outcome.workspace() + " " + HEAD)).toList()).as("the worktree add of the workspace").hasSize(1);
            assertThat(outcome.unitStarts()).as("systemd-run calls").hasSize(1);
            assertThat(outcome.unitStarts().getFirst()).as("the unit's working directory").contains("WorkingDirectory=/state/ws/" + ID.value());
        }
    }
}
