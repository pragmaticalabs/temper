package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.pragmatica.temper.v2.agent.adapter.HttpRecordTransport;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.upload.RecordTransport;
import org.pragmatica.temper.v2.agent.upload.UploadError;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.RecordBound;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.pragmatica.temper.v2.agent.EntryFixtures.KEY_VALUE;
import static org.pragmatica.temper.v2.agent.UploadFixture.ID;
import static org.assertj.core.api.Assertions.assertThat;


/// The record PUT against a fake controller (a local HTTP stub): the request is `PUT /agent/v1/records/<id>` with the key, the body
/// carries the record's EXACT bytes (base64, never parsed and written again) beside the archive's own bytes (base64), every status is an answer, a failure to talk
/// is `Unreachable` and never carries the key, and a pair over `RecordBound.STORED_LIMIT` is never sent.
class HttpRecordTransportTest {
    private static final byte[] UNTIDY = "  {\"id\" :\"t00000000001\" ,\n  \"epoch\":7 }\n".getBytes(StandardCharsets.UTF_8);

    private HttpServer server;
    private final List<String> methods = new CopyOnWriteArrayList<>();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<String> keys = new CopyOnWriteArrayList<>();
    private final List<byte[]> bodies = new CopyOnWriteArrayList<>();
    private final AtomicInteger status = new AtomicInteger(201);

    @BeforeEach
    void startFakeController() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/",
                             exchange -> {
                                 methods.add(exchange.getRequestMethod());
                                 paths.add(exchange.getRequestURI().getPath());
                                 keys.add(String.valueOf(exchange.getRequestHeaders().getFirst("X-API-Key")));
                                 bodies.add(exchange.getRequestBody().readAllBytes());
                                 exchange.sendResponseHeaders(status.get(), -1);
                                 exchange.close();
                             });
        server.start();
    }

    @AfterEach
    void stopFakeController() {
        server.stop(0);
    }

    private RecordTransport transport() {
        return transport(server.getAddress().getPort());
    }

    private static RecordTransport transport(int port) {
        return HttpRecordTransport.httpRecordTransport(HttpClient.newHttpClient(), URI.create("http://127.0.0.1:" + port), AgentKey.agentKey(KEY_VALUE).unwrap());
    }

    /// Not text at all: the archive is the tar's own bytes, whatever they are.
    private static byte[] archive() {
        return new byte[]{'l', 'o', 'g', 0, 1, (byte) 0xff, '"', '\n', (byte) 0xc3};
    }

    @Test
    void theRequestIsAPutToTheRecordsRouteWithTheKey() {
        transport().put(ID, UNTIDY, archive()).unwrap();
        assertThat(methods).containsExactly("PUT");
        assertThat(paths).containsExactly("/agent/v1/records/t00000000001");
        assertThat(keys).containsExactly(KEY_VALUE);
    }

    @Test
    void theRecordTravelsAsBase64OfTheFilesExactBytes() {
        transport().put(ID, UNTIDY, archive()).unwrap();

        assertThat(Base64.getDecoder().decode(recordB64())).isEqualTo(UNTIDY);
    }

    @Test
    void aRecordWithReorderedKeysAndExtraSpacesIsNotNormalised() {
        var reordered = "{ \"epoch\" : 7,\n\"id\":   \"t00000000001\" , \"host\":\"h\"}  \n".getBytes(StandardCharsets.UTF_8);

        transport().put(ID, reordered, archive()).unwrap();

        assertThat(Base64.getDecoder().decode(recordB64())).isEqualTo(reordered);
    }

    @Test
    void aRecordThatIsNotJsonAtAllStillTravelsUnchanged() {
        var opaque = new byte[]{0, 1, (byte) 0xff, '{', (byte) 0xc3};

        transport().put(ID, opaque, archive()).unwrap();

        assertThat(Base64.getDecoder().decode(recordB64())).isEqualTo(opaque);
    }

    @Test
    void theArchiveTravelsAsBase64OfTheTarsExactBytes() {
        transport().put(ID, UNTIDY, archive()).unwrap();

        assertThat(Base64.getDecoder().decode(part("archive_b64"))).isEqualTo(archive());
    }

    @Test
    void theBodyIsOneJsonDocumentOfTheRecordAndTheArchive() {
        transport().put(ID, UNTIDY, archive()).unwrap();

        var parsed = ProtocolJson.mapper().readString(new String(bodies.getFirst(), StandardCharsets.UTF_8), Map.class).unwrap();
        assertThat(parsed.keySet()).containsExactlyInAnyOrder("record_b64", "archive_b64");
    }

    private String recordB64() {
        return part("record_b64");
    }

    private String part(String name) {
        var parsed = ProtocolJson.mapper().readString(new String(bodies.getFirst(), StandardCharsets.UTF_8), Map.class).unwrap();

        return String.valueOf(parsed.get(name));
    }

    @Test
    void everyStatusIsAnAnswer() {
        for (var code : List.of(201, 200, 409, 413, 503)) {
            status.set(code);
            assertThat(transport().put(ID, UNTIDY, archive()).unwrap().status()).isEqualTo(code);
        }
    }

    @Test
    void aFailureToTalkIsUnreachableAndNeverCarriesTheKey() throws Exception {
        try (var nothing = UnlistenedPort.hold()) {
            var failed = transport(nothing.port()).put(ID, UNTIDY, archive());

            assertThat(FixtureCauses.of(failed)).isInstanceOf(UploadError.Unreachable.class);
            assertThat(FixtureCauses.of(failed).message()).doesNotContain(KEY_VALUE);
        }
    }

    @Test
    void aPairOneByteOverTheBoundIsNeverSent() {
        var record = new byte[(int) (RecordBound.STORED_LIMIT - archive().length + 1)];
        var failed = transport().put(ID, record, archive());

        assertThat(FixtureCauses.of(failed)).isInstanceOf(UploadError.TooLarge.class);
        assertThat(methods).isEmpty();
    }

    @Test
    void aPairOfExactlyTheBoundIsSent_andItsBodyIsWithinTheEncodedCap() {
        var record = new byte[(int) (RecordBound.STORED_LIMIT - archive().length)];

        Arrays.fill(record, (byte)' ');
        var sent = transport().put(ID, record, archive());

        assertThat(sent.isSuccess()).isTrue();
        assertThat(methods).containsExactly("PUT");
        assertThat((long) bodies.getFirst().length).isLessThanOrEqualTo(RecordBound.encodedLimit());
        assertThat(Base64.getDecoder().decode(recordB64()).length + Base64.getDecoder().decode(part("archive_b64")).length).isEqualTo(RecordBound.STORED_LIMIT);
    }
}
