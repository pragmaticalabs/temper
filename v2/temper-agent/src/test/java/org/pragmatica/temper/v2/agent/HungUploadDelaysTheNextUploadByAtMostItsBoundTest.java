package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.HttpRecordTransport;
import org.pragmatica.temper.v2.agent.adapter.UploadWorker;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.agent.upload.RecordUploader;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V241-R1 ruling on item 1, worker level: the upload worker is one thread, so a hung upload delays the NEXT upload, by at most the bound of one upload and not by the retries a call used to make. The controller holds
/// the first ticket's `PUT`; the transport's bound is 200 ms (the production one is 30 s, `HttpRecordTransport.TIMEOUT`); the second ticket's `PUT` reaches the controller within the bound plus a slack that is far
/// below what three attempts and their waits (1 s + 2 s) would take.
class HungUploadDelaysTheNextUploadByAtMostItsBoundTest {
    private static final Duration BOUND = Duration.ofMillis(200);
    private static final long SLACK_MILLIS = 1500;
    private static final long SECOND_ANSWER_DELAY_MILLIS = 300;
    private static final TicketId FIRST = TicketId.fromWire("t00000000001");
    private static final TicketId SECOND = TicketId.fromWire("t00000000002");

    private static final class Controller implements AutoCloseable {
        final Map<String, Long> firstArrival = new ConcurrentHashMap<>();
        final CountDownLatch bothArrived = new CountDownLatch(2);
        private final CountDownLatch release = new CountDownLatch(1);
        private final HttpServer server;

        Controller() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/agent/v1/records/", exchange -> {
                exchange.getRequestBody().readAllBytes();
                var ticket = exchange.getRequestURI().getPath();

                if (firstArrival.putIfAbsent(ticket, System.nanoTime()) == null) {
                    bothArrived.countDown();
                }
                if (ticket.endsWith(FIRST.value())) {
                    hold();
                } else {
                    pause(SECOND_ANSWER_DELAY_MILLIS);
                }
                exchange.sendResponseHeaders(201, -1);
                exchange.close();
            });
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.start();
        }

        private static void pause(long millis) {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void hold() {
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        URI url() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        }

        long arrival(TicketId id) {
            return firstArrival.get(HttpRecordTransport.ROUTE + id.value());
        }

        @Override
        public void close() {
            release.countDown();
            server.stop(0);
        }
    }

    private static UploadFixture sealed(Path dir) throws Exception {
        var fixture = UploadFixture.under(dir);

        for (var id : List.of(FIRST, SECOND)) {
            fixture.file(id, "archive.tar", UploadFixture.ARCHIVE).file(id, "record.json", "{\"id\":\"x\"}".getBytes(StandardCharsets.UTF_8)).file(id, BookPaths.DURABLE, new byte[0]);
        }
        return fixture;
    }

    @Test
    void aHungUpload_delaysTheNextUploadByAtMostItsBound(@TempDir Path dir) throws Exception {
        var executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());

        try (var controller = new Controller()) {
            var fixture = sealed(dir);
            var alarms = new ArrayList<TicketAlarm>();
            var transport = HttpRecordTransport.httpRecordTransport(HttpClient.newHttpClient(), controller.url(), AgentKey.agentKey(EntryFixtures.KEY_VALUE).unwrap(), BOUND);
            var worker = UploadWorker.uploadWorker(RecordUploader.recordUploader(fixture.files, fixture.buffer, transport, alarm -> {}), executor, alarms::add, fixture.quarantine());

            worker.hand(FIRST).unwrap();
            worker.hand(SECOND).unwrap();
            assertThat(controller.bothArrived.await(20, TimeUnit.SECONDS)).as("both PUTs reached the controller").isTrue();
            assertThat(TimeUnit.NANOSECONDS.toMillis(controller.arrival(SECOND) - controller.arrival(FIRST))).as("the next upload starts within the bound of the hung one, plus slack")
                                                                                                           .isLessThan(BOUND.toMillis() + SLACK_MILLIS);
            executor.shutdown();
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).as("the worker finished the second upload before the temp directory is discarded (#528)").isTrue();
        } finally {
            executor.shutdownNow();
        }
    }
}
