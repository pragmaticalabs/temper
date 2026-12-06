package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetSocketAddress;

import com.sun.net.httpserver.HttpServer;

/// The controller of a test that is about something other than the record path: it answers every record `PUT` with the `409` the production uploader retries without an
/// alarm (the poll has not stated the hash), so the upload step of the production wiring runs and changes nothing a test reads. One loopback server per JVM.
final class QuietController {
    private static final String URL = started();

    private QuietController() {}

    static String url() {
        return URL;
    }

    private static String started() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

            server.createContext("/", exchange -> {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(409, -1);
                exchange.close();
            });
            server.start();
            return "http://127.0.0.1:" + server.getAddress().getPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
