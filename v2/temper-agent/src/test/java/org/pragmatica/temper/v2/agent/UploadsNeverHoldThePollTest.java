package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V241-R1 item 1: the poll thread makes no network call but the poll. A record upload can take ~183 s (3 attempts of 60 s and their waits), the poll that would carry it must never wait: T = 60 s
/// derives STALE, with jobs running. The upload runs on the background worker; each poll hands work to it and reads the outcomes it finished. Here the controller HOLDS the `PUT` (a hung upload,
/// the 3 minutes stood for by a latch: no clock, no sleep), and the polls go on, each on time, with ONE upload in flight for the ticket however many polls pass; when the controller answers,
/// a later poll finds the record uploaded.
class UploadsNeverHoldThePollTest {
    private static final int SECONDS = 10;

    private static final class HungController implements AutoCloseable {
        final AtomicInteger puts = new AtomicInteger();
        final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final HttpServer server;

        HungController() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/agent/v1/records/", exchange -> {
                exchange.getRequestBody().readAllBytes();
                puts.incrementAndGet();
                entered.countDown();
                try {
                    release.await(120, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.sendResponseHeaders(201, -1);
                exchange.close();
            });
            server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        void release() {
            release.countDown();
        }

        @Override
        public void close() {
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    void aHungUpload_doesNotStopThePolls_andOnlyOneUploadIsInFlightForTheTicket(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var controller = new HungController()) {
            var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
            var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), controller.url());
            var loop = wiring.loopSending(WiredFixture.quiet(quiet),
                                          new ArrayList<>(),
                                          Collections.nCopies(60, ProductionWiringFixture.running(List.of(SealFixture.TICKET))));

            wiring.started(SealFixture.TICKET, host.windows().baseline().unwrap());
            StartPathFixture.pollsOnTime(loop, SECONDS);
            assertThat(controller.entered.await(SECONDS, TimeUnit.SECONDS)).as("the upload began, off the poll").isTrue();
            for (var poll = 0; poll < 6; poll++) {
                StartPathFixture.pollsOnTime(loop, SECONDS);
            }
            assertThat(controller.puts.get()).as("one upload in flight for the ticket, however many polls pass").isEqualTo(1);
            assertThat(wiring.has(SealFixture.TICKET, UploadPaths.UPLOADED)).as("not uploaded while the controller holds the PUT").isFalse();
            controller.release();
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(SealFixture.TICKET, UploadPaths.UPLOADED), SECONDS)).as("uploaded once the controller answers").isTrue();
        }
    }
}
