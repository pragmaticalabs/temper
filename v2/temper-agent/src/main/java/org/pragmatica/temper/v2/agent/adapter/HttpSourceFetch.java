package org.pragmatica.temper.v2.agent.adapter;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.agent.source.SourceFetch;


/// `GET /agent/v1/sources/<sha256>` (design 11.1) over `java.net.http`, the key in `X-API-Key` as on the poll. The body is read as
/// bytes, never decoded. A status other than `200`, and any failure to talk, is a `NotFetched` naming the status or the failure and
/// never the key. A name that is not a sha256 is refused before a request is built, so it never reaches the path. The bytes are
/// not trusted here: the workspace hashes them against the name.
public sealed interface HttpSourceFetch {
    String ROUTE = "/agent/v1/sources/";
    String SHA256 = "[0-9a-f]{64}";
    Duration TIMEOUT = Duration.ofMinutes(5);

    static SourceFetch httpSourceFetch(HttpClient client, URI controller, AgentKey key) {
        return sha256 -> named(sha256).flatMap(name -> request(controller, key, name))
                              .flatMap(request -> send(client, request, sha256))
                              .flatMap(response -> bytes(response, sha256));
    }

    private static Result<String> named(String sha256) {
        return Verify.ensure(sha256,
                             Verify.Is::matches,
                             SHA256,
                             name -> SourceError.NotFetched.notFetched(name, "not a sha256"));
    }

    private static Result<HttpRequest> request(URI controller, AgentKey key, String name) {
        return Result.lift(failed(name),
                           (ThrowingFn0<HttpRequest>)() -> HttpRequest.newBuilder(controller.resolve(ROUTE + name))
                                                                      .timeout(TIMEOUT)
                                                                      .header(HttpPollTransport.KEY_HEADER,
                                                                              key.value())
                                                                      .GET()
                                                                      .build());
    }

    private static Result<HttpResponse<byte[]>> send(HttpClient client, HttpRequest request, String name) {
        return Result.lift(failed(name),
                           (ThrowingFn0<HttpResponse<byte[]>>)() -> client.send(request, BodyHandlers.ofByteArray()));
    }

    private static Result<byte[]> bytes(HttpResponse<byte[]> response, String name) {
        return response.statusCode() == 200
               ? Result.success(response.body())
               : SourceError.NotFetched.notFetched(name,
                                                   "the controller answered " + response.statusCode())
                                       .result();
    }

    private static Fn1<Cause, Throwable> failed(String name) {
        return thrown -> SourceError.NotFetched.notFetched(name,
                                                           Causes.fromThrowable(thrown).message());
    }

    record unused() implements HttpSourceFetch {}
}
