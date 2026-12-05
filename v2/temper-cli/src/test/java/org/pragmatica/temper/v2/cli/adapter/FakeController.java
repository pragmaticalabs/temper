package org.pragmatica.temper.v2.cli.adapter;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/// A local in-JVM stand-in for the controller (no host, no real controller): one handler per path prefix, each request logged as
/// `path|X-API-Key`. Serves whatever the test scripts, so a verdict name this CLI does not know can be served too.
final class FakeController implements AutoCloseable {
    /// What one route answers: the status and the body.
    record Reply(int status, String body) {
        static Reply ok(String body) {
            return new Reply(200, body);
        }
    }

    private final HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();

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

    private void answer(HttpExchange exchange, Function<String, Reply> route) throws IOException {
        var path = exchange.getRequestURI().getPath();

        requests.add(path + "|" + exchange.getRequestHeaders().getFirst("X-API-Key"));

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

    List<String> requests() {
        return requests;
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
