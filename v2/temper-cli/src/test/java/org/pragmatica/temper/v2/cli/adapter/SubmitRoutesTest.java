package org.pragmatica.temper.v2.cli.adapter;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;

import static org.assertj.core.api.Assertions.assertThat;

/// The two routes of the source bundle WP as the client speaks them: `POST /api/v1/sources` carries the bundle's bytes as octets
/// under the key and answers the sha256 as text; `POST /api/v1/tickets` carries the submit JSON. A `400` or `422` of the submit is
/// the controller refusing the spec (usage, 30, its text kept); `401` and `403` are auth (31).
class SubmitRoutesTest {
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<byte[]> bodies = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String answer = "";
    private HttpServer server;
    private ControllerClient client;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + "|"
                         + exchange.getRequestHeaders().getFirst("X-API-Key") + "|"
                         + exchange.getRequestHeaders().getFirst("Content-Type"));
            bodies.add(exchange.getRequestBody().readAllBytes());

            var reply = answer.getBytes(StandardCharsets.UTF_8);

            exchange.sendResponseHeaders(status, reply.length == 0 ? -1 : reply.length);
            if (reply.length > 0) {
                exchange.getResponseBody().write(reply);
            }
            exchange.close();
        });
        server.start();
        client = ControllerClient.controllerClient(FakeController.link("http://127.0.0.1:" + server.getAddress().getPort()), "k-submit", Duration.ofSeconds(5));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static String ok(Result<String> result) {
        assertThat(result.isSuccess()).as("" + result.fold(cause -> cause.message(), _ -> "")).isTrue();
        return result.unwrap();
    }

    @Test
    void upload_postsTheRawBytesUnderTheKey_andAnswersTheSha() {
        answer = "a".repeat(64);

        var sha = ok(client.upload(new byte[]{0, 1, (byte) 0xff, 3}));

        assertThat(sha).isEqualTo("a".repeat(64));
        assertThat(requests).containsExactly("POST /api/v1/sources|k-submit|application/octet-stream");
        assertThat(bodies.getFirst()).containsExactly(0, 1, (byte) 0xff, 3);
    }

    @Test
    void submit_postsTheJsonUnderTheKey_andAnswersTheBody() {
        answer = "{\"id\":\"t-1\"}";

        assertThat(ok(client.submit("{\"lane\":\"l\"}"))).isEqualTo("{\"id\":\"t-1\"}");
        assertThat(requests).containsExactly("POST /api/v1/tickets|k-submit|application/json");
        assertThat(new String(bodies.getFirst(), StandardCharsets.UTF_8)).isEqualTo("{\"lane\":\"l\"}");
    }

    @Test
    void aSubmitTheControllerRefuses_is30WithItsText() {
        status = 422;
        answer = "No source " + "c".repeat(64) + " in the blob store";

        var refused = client.submit("{}").fold(cause -> cause, _ -> null);

        assertThat(refused).isInstanceOf(Refusal.class);
        assertThat(((Refusal) refused).code()).isEqualTo(30);
        assertThat(refused.message()).contains("422").contains("No source");

        status = 400;
        assertThat(((Refusal) client.submit("{}").fold(cause -> cause, _ -> null)).code()).isEqualTo(30);
    }

    @Test
    void aRefusedKey_isAuth31_onBothRoutes() {
        status = 403;

        assertThat(((ReadFailure) client.upload(new byte[1]).fold(cause -> cause, _ -> null)).code()).isEqualTo(31);
        assertThat(((ReadFailure) client.submit("{}").fold(cause -> cause, _ -> null)).code()).isEqualTo(31);
    }

    @Test
    void aBundleTheControllerFindsTooLarge_is30NamingTheCap() {
        status = 413;

        var refused = client.upload(new byte[1]).fold(cause -> cause, _ -> null);

        assertThat(refused).isInstanceOf(Refusal.class);
        assertThat(((Refusal) refused).code()).isEqualTo(30);
        assertThat(refused.message()).contains("64 MiB");
    }
}
