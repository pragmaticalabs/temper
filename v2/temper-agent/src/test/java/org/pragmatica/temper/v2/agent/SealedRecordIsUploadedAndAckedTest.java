package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// RP-A through the agent's own composition (C-SSTART-RATCHET B, C-V233-R2): a record sealed by the poll is handed to the background worker by the poll's extras step (C-V241-R1 item 1: the upload runs off the poll thread, so the tests wait for it), a
/// `PUT` before the poll has stated its hash is the controller's `409` and is retried (never an alarm), and the controller's `acks[]` removes the buffer
/// in `AckHandler`'s `DELETE_ORDER`. A cleanup a stop interrupted after ANY removal is completed by the next poll of a restarted agent, with no ack in the
/// answer, with no alarm and no new upload. The controller is a real loopback server, so the production `HttpRecordTransport` and the production wiring
/// are what is driven.
class SealedRecordIsUploadedAndAckedTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);
    private static final TicketId ID = SealFixture.TICKET;
    private static final List<String> DELETE_ORDER = List.of(UploadPaths.ARCHIVE, UploadPaths.LOG_TAIL, UploadPaths.REPORTS, BookPaths.ACCEPT, BookPaths.GRANT, BookPaths.DURABLE, BookPaths.SEALED, UploadPaths.UPLOADED);

    /// A controller that answers `409` until a poll body has stated the record's hash, then `201`.
    private static final class Controller implements AutoCloseable {
        final List<PollBody> polls = new CopyOnWriteArrayList<>();
        final List<Integer> answers = new CopyOnWriteArrayList<>();
        private final HttpServer server;

        Controller() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/agent/v1/records/", exchange -> {
                exchange.getRequestBody().readAllBytes();
                var stated = polls.stream().anyMatch(body -> body.sealed().stream().anyMatch(sealed -> exchange.getRequestURI().getPath().endsWith("/" + sealed.id().value())));
                var status = stated ? 201 : 409;

                answers.add(status);
                exchange.sendResponseHeaders(status, -1);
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

    private static boolean has(ProductionWiringFixture wiring, String file) {
        return wiring.has(ID, file);
    }

    private static final int SECONDS = 10;

    /// The upload runs on the background worker: a test waits for what it did, polling the condition.
    private static boolean until(BooleanSupplier condition) throws InterruptedException {
        var end = System.nanoTime() + SECONDS * 1_000_000_000L;

        while (!condition.getAsBoolean() && System.nanoTime() < end) {
            Thread.sleep(20);
        }
        return condition.getAsBoolean();
    }

    /// The number of answers once it has not changed for 300 ms: a PUT of the worker that was in flight has landed.
    private static int settled(List<Integer> answers) throws InterruptedException {
        var count = answers.size();

        for (var stable = 0; stable < 3; stable++) {
            Thread.sleep(100);
            stable = answers.size() == count ? stable : -1;
            count = answers.size();
        }
        return count;
    }

    @Test
    void aSealedRecord_isPutOnTheNextPoll_andTheAckRemovesItInDeleteOrder(@TempDir Path root, @TempDir Path state) throws Exception {
        try (var controller = new Controller()) {
            var host = SealFixture.of(root, ENDED);
            var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), controller.url());
            var running = Collections.nCopies(100, ProductionWiringFixture.running(List.of(ID)));
            var loop = wiring.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet")), controller.polls, running);
            var ack = ProductionWiringFixture.stating(List.of(), List.of(ID), Option.none(), Option.none(), List.of());
            var acking = wiring.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet")), controller.polls, List.of(ack));

            wiring.started(ID, host.windows().baseline().unwrap());
            loop.pollOnce().unwrap();
            assertThat(has(wiring, BookPaths.DURABLE)).as("sealed by the first poll").isTrue();
            assertThat(until(() -> controller.answers.size() == 1)).as("the first PUT").isTrue();
            assertThat(controller.answers).as("the PUT of the first poll: its hash is not yet stated").containsExactly(409);
            assertThat(has(wiring, UploadPaths.UPLOADED)).as("uploaded after a 409").isFalse();
            assertThat(StartPathFixture.pollsUntil(loop, () -> has(wiring, UploadPaths.UPLOADED), SECONDS)).as("uploaded after the 201").isTrue();
            assertThat(controller.answers).as("the PUTs: the 409 of before the statement, then the 201 (the record is sent again until the ack)").startsWith(409, 201);
            assertThat(has(wiring, BookPaths.SEALED)).as("the record is kept until the ack").isTrue();
            acking.pollOnce().unwrap();
            assertThat(DELETE_ORDER.stream().filter(file -> has(wiring, file)).toList()).as("what the ack left").isEmpty();
            assertThat(wiring.alarms).as("alarms").isEmpty();
        }
    }

    @Test
    void aCleanupInterruptedAfterAnyRemoval_isCompletedByTheNextPollOfARestartedAgent_withoutAnAckOrAnAlarm(@TempDir Path root, @TempDir Path state) throws Exception {
        for (var removed = 1; removed <= DELETE_ORDER.size(); removed++) {
            try (var controller = new Controller()) {
                var dir = Files.createTempDirectory(state, "run");
                var host = SealFixture.of(Files.createTempDirectory(root, "host"), ENDED);
                var wiring = new ProductionWiringFixture(dir, host.runner(), host.root(), controller.url());
                var loop = wiring.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet")),
                                              controller.polls,
                                              Collections.nCopies(100, ProductionWiringFixture.running(List.of(ID))));

                wiring.started(ID, host.windows().baseline().unwrap());
                loop.pollOnce().unwrap();
                assertThat(StartPathFixture.pollsUntil(loop, () -> has(wiring, UploadPaths.UPLOADED), SECONDS)).as("uploaded before the stop at removal " + removed).isTrue();
                for (var file : DELETE_ORDER.subList(0, removed)) {
                    Files.deleteIfExists(wiring.ticket(ID).resolve(file));
                }

                var before = settled(controller.answers);
                var restarted = new ProductionWiringFixture(dir, host.runner(), host.root(), controller.url());
                var polled = restarted.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet")), controller.polls, List.of(ProductionWiringFixture.running(List.of()))).pollOnce();

                assertThat(polled.isSuccess()).as("the poll after the stop at removal " + removed).isTrue();
                assertThat(DELETE_ORDER.stream().filter(file -> has(restarted, file)).toList()).as("what is left after the stop at removal " + removed).isEmpty();
                assertThat(restarted.alarms).as("alarms after removal " + removed).isEmpty();
                assertThat(settled(controller.answers)).as("no upload by the restarted agent after the stop at removal " + removed).isEqualTo(before);
                assertThat(controller.answers).as("the record was stored before the stop").contains(201);
            }
        }
    }
}
