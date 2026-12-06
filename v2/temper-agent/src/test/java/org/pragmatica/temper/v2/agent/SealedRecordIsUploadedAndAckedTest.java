package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// RP-A through the agent's own composition (C-SSTART-RATCHET B, C-V233-R2): a record sealed by the poll is uploaded from the poll's extras step, a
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

    @Test
    void aSealedRecord_isPutOnTheNextPoll_andTheAckRemovesItInDeleteOrder(@TempDir Path root, @TempDir Path state) throws Exception {
        try (var controller = new Controller()) {
            var host = SealFixture.of(root, ENDED);
            var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), controller.url());
            var ack = ProductionWiringFixture.stating(List.of(), List.of(ID), Option.none(), Option.none(), List.of());
            var loop = wiring.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet")),
                                          controller.polls,
                                          List.of(ProductionWiringFixture.running(List.of(ID)), ProductionWiringFixture.running(List.of(ID)), ack));

            wiring.started(ID, host.windows().baseline().unwrap());
            loop.pollOnce().unwrap();
            assertThat(has(wiring, BookPaths.DURABLE)).as("sealed by the first poll").isTrue();
            assertThat(controller.answers).as("the PUT of the first poll: its hash is not yet stated").containsExactly(409);
            assertThat(has(wiring, UploadPaths.UPLOADED)).as("uploaded after a 409").isFalse();
            loop.pollOnce().unwrap();
            assertThat(controller.answers).as("the PUT of the second poll").containsExactly(409, 201);
            assertThat(has(wiring, UploadPaths.UPLOADED)).as("uploaded after the 201").isTrue();
            assertThat(has(wiring, BookPaths.SEALED)).as("the record is kept until the ack").isTrue();
            loop.pollOnce().unwrap();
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
                                              List.of(ProductionWiringFixture.running(List.of(ID)), ProductionWiringFixture.running(List.of(ID))));

                wiring.started(ID, host.windows().baseline().unwrap());
                loop.pollOnce().unwrap();
                loop.pollOnce().unwrap();
                for (var file : DELETE_ORDER.subList(0, removed)) {
                    Files.deleteIfExists(wiring.ticket(ID).resolve(file));
                }

                var restarted = new ProductionWiringFixture(dir, host.runner(), host.root(), controller.url());
                var polled = restarted.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet")), controller.polls, List.of(ProductionWiringFixture.running(List.of()))).pollOnce();

                assertThat(polled.isSuccess()).as("the poll after the stop at removal " + removed).isTrue();
                assertThat(DELETE_ORDER.stream().filter(file -> has(restarted, file)).toList()).as("what is left after the stop at removal " + removed).isEmpty();
                assertThat(restarted.alarms).as("alarms after removal " + removed).isEmpty();
                assertThat(controller.answers).as("no upload after the stop at removal " + removed).containsExactly(409, 201);
            }
        }
    }
}
