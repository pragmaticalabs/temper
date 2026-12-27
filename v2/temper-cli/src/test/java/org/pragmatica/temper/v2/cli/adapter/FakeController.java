package org.pragmatica.temper.v2.cli.adapter;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.link.ControllerLink;

/// A local in-JVM stand-in for the controller (no host, no real controller): one handler per path prefix, each request logged as
/// `path|X-API-Key`. Serves whatever the test scripts, so a verdict name this CLI does not know can be served too.
final class FakeController implements AutoCloseable {
    /// What one route answers: the status and the body.
    record Reply(int status, String body) {
        static Reply ok(String body) {
            return new Reply(200, body);
        }
    }

    // HANG bounds only the cases that assert Unreachable on a hung or absent controller. Every read that asserts a verdict, record,
    // hash or status uses READ: the first exchange in a fresh fork is cold (JDK HttpClient init, HttpServer, mapper, JIT) and runs
    // while 6 forks share the host, so a 300 ms budget there raced the cold start instead of bounding the client (#446).
    static final Duration HANG = Duration.ofMillis(300);
    static final Duration READ = Duration.ofSeconds(10);

    private final HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private final AtomicBoolean firstSeen = new AtomicBoolean();
    private volatile long firstDelayMillis;

    private FakeController(HttpServer server) {
        this.server = server;
    }

    static FakeController serving(String prefix, Function<String, Reply> route) throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var fake = new FakeController(server);

        server.createContext(prefix, exchange -> fake.answer(exchange, route));
        server.start();

        return fake;
    }

    FakeController also(String prefix, Function<String, Reply> route) {
        server.createContext(prefix, exchange -> answer(exchange, route));

        return this;
    }

    /// Delays only the first response by `millis`: the cold first exchange of a fresh fork under contention, made reproducible.
    FakeController slowFirstResponse(long millis) {
        firstDelayMillis = millis;

        return this;
    }

    private void delayIfFirst() {
        if (firstDelayMillis > 0 && firstSeen.compareAndSet(false, true)) {
            try {
                Thread.sleep(firstDelayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void answer(HttpExchange exchange, Function<String, Reply> route) throws IOException {
        var path = exchange.getRequestURI().getPath();

        queries.add(String.valueOf(exchange.getRequestURI().getRawQuery()));
        bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        requests.add(path + "|" + exchange.getRequestHeaders().getFirst("X-API-Key"));

        delayIfFirst();

        var reply = route.apply(path);
        var body = reply.body().getBytes(StandardCharsets.UTF_8);

        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);

        if (body.length > 0) {
            exchange.getResponseBody().write(body);
        }

        exchange.close();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    ControllerLink link() {
        return link(url());
    }

    static ControllerLink link(String url) {
        return ControllerLink.controllerLink(url, Option.none()).unwrap();
    }

    /// The raw query of each request in arrival order (`null` printed as `null` when there is none).
    List<String> queries() {
        return queries;
    }

    List<String> requests() {
        return requests;
    }

    /// The body of each request in arrival order, empty when it had none.
    List<String> bodies() {
        return bodies;
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
