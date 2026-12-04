package org.pragmatica.temper.v2.cli.github;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.sun.net.httpserver.HttpServer;

/// A JDK HttpServer standing for the controller's /api/v1/accepts: answers one scripted status and body to every request and records
/// what it was asked (method, path with query, X-API-Key, body).
final class FakeController implements AutoCloseable {
    record Seen(String method, String target, String key, String body) {}

    private final HttpServer server;
    final List<Seen> seen = new ArrayList<>();
    private volatile int status = 200;
    private volatile String answer = "[]";

    FakeController() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/",
                             exchange -> {
                                 var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                                 synchronized (seen) {
                                     seen.add(new Seen(exchange.getRequestMethod(),
                                                       exchange.getRequestURI().toString(),
                                                       exchange.getRequestHeaders().getFirst("X-API-Key"),
                                                       body));
                                 }
                                 var bytes = answer.getBytes(StandardCharsets.UTF_8);
                                 exchange.sendResponseHeaders(status, bytes.length);
                                 exchange.getResponseBody().write(bytes);
                                 exchange.close();
                             });
        server.start();
    }

    FakeController answers(int status, String body) {
        this.status = status;
        this.answer = body;
        return this;
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    int port() {
        return server.getAddress().getPort();
    }

    Seen only() {
        synchronized (seen) {
            return seen.getLast();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
