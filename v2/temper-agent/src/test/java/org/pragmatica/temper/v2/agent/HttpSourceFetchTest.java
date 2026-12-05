package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.HttpSourceFetch;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.agent.source.SourceFetch;

import static org.assertj.core.api.Assertions.assertThat;

/// The agent's fetch of a bundle (`GET /agent/v1/sources/<sha256>`, design 11.1) against a local stand-in for the controller: the
/// bytes come back exactly as served (binary, not decoded), the request carries the agent key, and a status other than `200` is a
/// `NotFetched` that names the status and never the key.
class HttpSourceFetchTest {
    private static final String KEY = "agent-key-0123456789abcdef";
    private static final String SHA = "d".repeat(64);

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile byte[] reply = new byte[0];
    private volatile boolean endless;
    private final AtomicLong streamed = new AtomicLong();
    private HttpServer server;
    private SourceFetch fetch;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + "|" + exchange.getRequestHeaders().getFirst("X-API-Key"));

            if (endless) {
                stream(exchange);
                return;
            }

            var bytes = reply;

            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
        fetch = HttpSourceFetch.httpSourceFetch(HttpClient.newHttpClient(),
                                                URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                                                AgentKey.agentKey(KEY).unwrap());
    }

    /// A body with no `Content-Length` that goes on until the client goes away: written in 64 KiB chunks, counted, and cut at twice the cap
    /// so that a client that never stops reading still ends the test (it then holds the whole body, which is what the test names).
    private void stream(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        var chunk = new byte[64 << 10];

        exchange.sendResponseHeaders(200, 0);
        try (var body = exchange.getResponseBody()) {
            while (streamed.get() < 2 * SourceError.TooLarge.LIMIT) {
                body.write(chunk);
                streamed.addAndGet(chunk.length);
            }
        } catch (IOException clientGone) {
            // the client stopped reading: the stream ends here
        }
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void fetch_asksTheSourceRouteUnderTheKey_andReturnsTheBytesAsServed() {
        reply = new byte[]{0, 1, (byte) 0xff, (byte) 0x80, 7};

        var fetched = fetch.fetch(SHA);

        assertThat(fetched.isSuccess()).as(describe(fetched)).isTrue();
        assertThat(fetched.unwrap()).containsExactly(0, 1, (byte) 0xff, (byte) 0x80, 7);
        assertThat(requests).containsExactly("GET /agent/v1/sources/" + SHA + "|" + KEY);
    }

    @Test
    void aStatusOtherThan200_isNotFetched_namingTheStatusAndNeverTheKey() {
        status = 404;

        var missing = fetch.fetch(SHA);

        assertThat(missing.isFailure()).isTrue();
        assertThat(missing.<Cause>fold(cause -> cause, _ -> null)).isInstanceOf(SourceError.NotFetched.class);
        assertThat(describe(missing)).contains("404").doesNotContain(KEY);

        status = 401;
        assertThat(describe(fetch.fetch(SHA))).contains("401").doesNotContain(KEY);
    }

    @Test
    void aServerThatStreamsWithoutEnd_isRefusedTooLargeAtTheCap_andTheReadStopsThere() {
        endless = true;

        var refused = fetch.fetch(SHA);

        assertThat(describe(refused)).as("a body without end is no bundle").startsWith("The source bundle is");
        assertThat(refused.<Cause>fold(cause -> cause, _ -> null)).isInstanceOf(SourceError.TooLarge.class);
        assertThat(streamed.get()).as("bytes the server wrote before the client stopped reading")
                                  .isLessThanOrEqualTo(SourceError.TooLarge.LIMIT + (16 << 20));
    }

    private static String describe(Result<byte[]> result) {
        return result.fold(cause -> cause.message(), bytes -> "ok " + bytes.length);
    }
}
