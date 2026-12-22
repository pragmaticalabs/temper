package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.HttpRecordTransport;
import org.pragmatica.temper.v2.agent.adapter.UploadWorker;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.agent.upload.RecordUploader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.EntryFixtures.KEY_VALUE;
import static org.pragmatica.temper.v2.agent.UploadFixture.ID;

/// #453 defect 3: a `409` on the record PUT has two causes that look the same on the status line. "The hash is not stated yet" heals at the next poll; "the ticket is already sealed" never does
/// (`Ticket.uploaded`: Sealed). The controller names the reason in the problem `detail` of its `409`, the agent tells the two apart: a sealed ticket ends the retries with its own alarm and keeps
/// the local copy; a `409` that names no reason (an older controller) keeps the not-yet-stated behaviour. The controller is a real loopback server, so the production `HttpRecordTransport` is driven.
class ConflictReasonDecidesTheUploadOutcomeTest {
    private static final byte[] SEALED = "{\"id\":\"t00000000001\"}".getBytes(StandardCharsets.UTF_8);

    private HttpServer server;
    private final List<String> puts = new CopyOnWriteArrayList<>();
    private final AtomicReference<String> body = new AtomicReference<>();

    @BeforeEach
    void startFakeController() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/",
                             exchange -> {
                                 puts.add(exchange.getRequestURI().getPath());
                                 exchange.getRequestBody().readAllBytes();
                                 var bytes = body.get().getBytes(StandardCharsets.UTF_8);

                                 exchange.getResponseHeaders().add("Content-Type", "application/problem+json");
                                 exchange.sendResponseHeaders(409, bytes.length);
                                 exchange.getResponseBody().write(bytes);
                                 exchange.close();
                             });
        server.start();
    }

    @AfterEach
    void stopFakeController() {
        server.stop(0);
    }

    private static String problem(String detail) {
        return "{\"type\":\"about:blank\",\"title\":\"Conflict\",\"status\":409" + detail + "}";
    }

    private RecordUploader uploader(UploadFixture fixture, List<Alarm> raised) {
        var transport = HttpRecordTransport.httpRecordTransport(HttpClient.newHttpClient(),
                                                                URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                                                                AgentKey.agentKey(KEY_VALUE).unwrap());

        return RecordUploader.recordUploader(fixture.files, fixture.buffer, transport, raised::add);
    }

    private static String kind(RecordUploader uploader) {
        return uploader.upload(ID).fold(cause -> cause.getClass().getSimpleName(), done -> "uploaded");
    }

    @Test
    void aConflictNamingASealedTicket_isTicketSealed_notNotYetStated(@TempDir Path dir) throws Exception {
        body.set(problem(",\"detail\":\"ticket-sealed\""));
        var fixture = UploadFixture.under(dir).sealedWith(SEALED);

        assertThat(kind(uploader(fixture, new ArrayList<>()))).isEqualTo("TicketSealed");
    }

    @Test
    void aConflictNamingASealedTicket_raisesUploadRefusedOnce_stopsSending_andQuarantinesTheFiles(@TempDir Path dir) throws Exception {
        body.set(problem(",\"detail\":\"ticket-sealed\""));
        var fixture = UploadFixture.under(dir).sealedWith(SEALED);
        var alarms = new ArrayList<TicketAlarm>();
        var worker = UploadWorker.uploadWorker(uploader(fixture, new ArrayList<>()), new InlineExecutor(), alarms::add, fixture.quarantine());

        for (var round = 0; round < 15; round++) {
            worker.hand(ID);
            worker.collect();
        }

        assertThat(alarms).hasSize(1);
        assertThat(alarms.getFirst().step()).isEqualTo("upload-refused");
        assertThat(alarms.getFirst().line()).contains(ID.value()).contains("never");
        assertThat(puts).as("one PUT: a sealed ticket is not retried").hasSize(1);
        assertThat(fixture.has(ID, "record.json")).as("the record left the ticket directory for the quarantine").isFalse();
        assertThat(fixture.has(ID, "archive.tar")).as("the archive left it too").isFalse();
        assertThat(dir.resolveSibling("quarantine").resolve(ID.value()).resolve("record.json")).as("the local copy is kept in quarantine").exists();
        assertThat(dir.resolveSibling("quarantine").resolve(ID.value()).resolve("archive.tar")).as("the archive too").exists();
    }

    @Test
    void aConflictNamingNoReason_isNotYetStated_asBefore(@TempDir Path dir) throws Exception {
        body.set(problem(""));
        var fixture = UploadFixture.under(dir).sealedWith(SEALED);
        var alarms = new ArrayList<TicketAlarm>();
        var worker = UploadWorker.uploadWorker(uploader(fixture, new ArrayList<>()), new InlineExecutor(), alarms::add, fixture.quarantine());

        assertThat(kind(uploader(fixture, new ArrayList<>()))).as("an older controller's 409 carries no reason").isEqualTo("NotYetStated");
        for (var round = 0; round < 10; round++) {
            worker.hand(ID);
            worker.collect();
        }

        assertThat(alarms).extracting(TicketAlarm::step).containsExactly("upload-unstated");
    }

    @Test
    void aConflictNamingAnUnknownReason_isNotYetStated_asBefore(@TempDir Path dir) throws Exception {
        body.set(problem(",\"detail\":\"Not the lease holder of t00000000001\""));
        var fixture = UploadFixture.under(dir).sealedWith(SEALED);

        assertThat(kind(uploader(fixture, new ArrayList<>()))).isEqualTo("NotYetStated");
    }

    @Test
    void aConflictNamingNotStated_isNotYetStated(@TempDir Path dir) throws Exception {
        body.set(problem(",\"detail\":\"not-stated\""));
        var fixture = UploadFixture.under(dir).sealedWith(SEALED);

        assertThat(kind(uploader(fixture, new ArrayList<>()))).isEqualTo("NotYetStated");
    }
}
