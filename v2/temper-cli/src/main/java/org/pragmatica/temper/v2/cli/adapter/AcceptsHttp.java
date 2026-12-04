package org.pragmatica.temper.v2.cli.adapter;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.gate.Accepts;
import org.pragmatica.temper.v2.cli.gate.AcceptsError;
import org.pragmatica.temper.v2.protocol.accept.Accept;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer;
import org.pragmatica.temper.v2.protocol.accept.AcceptPost;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;


/// The accepts over the controller's routes with `java.net.http`, the key in `X-API-Key`. MARKED GUESS: a one-class client until s5m's
/// `ControllerClient` is on this branch, then it folds into it. A connection failure, a timeout and a 5xx are `Unreachable`; 401 and 403
/// are `Auth`; a body this CLI cannot read, a row that is not the key asked for and any other status are `Protocol`.
public record AcceptsHttp(String baseUrl, String key, Duration timeout, HttpClient http) implements Accepts {
    private static final String PATH = "/api/v1/accepts";
    private static final Set<Integer> READ_OK = Set.of(200);
    private static final Set<Integer> POST_OK = Set.of(200, 201, 409);

    public static AcceptsHttp acceptsHttp(String baseUrl, String key, Duration timeout) {
        return new AcceptsHttp(baseUrl,
                               key,
                               timeout,
                               HttpClient.newBuilder().connectTimeout(timeout).build());
    }

    @Override
    public Result<Option<Accept>> find(long pr, String sha) {
        var query = "?pr=" + pr + "&sha=" + URLEncoder.encode(sha, StandardCharsets.UTF_8);

        return call("find accept " + pr + " " + sha,
                    () -> request(query).GET()
                                 .build(),
                    READ_OK).flatMap(body -> rows(body, pr, sha));
    }

    @Override
    public Result<AcceptAnswer> post(AcceptPost post) {
        var call = "post accept " + post.pr() + " " + post.sha();

        return ProtocolJson.mapper()
                           .writeAsString(post)
                           .mapError(cause -> AcceptsError.Protocol.protocol(call + ": " + cause.message()))
                           .flatMap(json -> call(call,
                                                 () -> request("").header("Content-Type", "application/json")
                                                              .POST(HttpRequest.BodyPublishers.ofString(json,
                                                                                                        StandardCharsets.UTF_8))
                                                              .build(),
                                                 POST_OK))
                           .flatMap(body -> ProtocolJson.mapper()
                                                        .readString(body, AcceptAnswer.class)
                                                        .mapError(cause -> AcceptsError.Protocol.protocol(call
                                                                                                         + ": " + cause.message())));
    }

    private HttpRequest.Builder request(String query) {
        return HttpRequest.newBuilder(URI.create(baseUrl + PATH + query))
                          .timeout(timeout)
                          .header("X-API-Key", key);
    }

    private Result<String> call(String what, ThrowingFn0<HttpRequest> request, Set<Integer> ok) {
        return Result.lift(cause -> AcceptsError.Unreachable.unreachable(what + ": " + cause),
                           (ThrowingFn0<HttpResponse<String>>)() -> http.send(request.apply(),
                                                                              HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)))
                     .flatMap(response -> status(what, response, ok));
    }

    private static Result<String> status(String what, HttpResponse<String> response, Set<Integer> ok) {
        var code = response.statusCode();

        return ok.contains(code)
               ? Result.success(response.body())
               : failure(what, code).result();
    }

    private static AcceptsError failure(String what, int code) {
        return code == 401 || code == 403
               ? AcceptsError.Auth.auth(what + ": status " + code)
               : code >= 500
                 ? AcceptsError.Unreachable.unreachable(what + ": status " + code)
                 : AcceptsError.Protocol.protocol(what + ": unexpected status " + code);
    }

    /// None or one row, and the row is exactly the key asked for: the controller's lookup is not trusted to filter.
    private static Result<Option<Accept>> rows(String body, long pr, String sha) {
        return ProtocolJson.mapper()
                           .readString(body, Accept[].class)
                           .mapError(cause -> AcceptsError.Protocol.protocol("accepts body: " + cause.message()))
                           .flatMap(rows -> one(rows, pr, sha));
    }

    private static Result<Option<Accept>> one(Accept[] rows, long pr, String sha) {
        return switch (rows.length) {
            case 0 -> Result.success(Option.none());
            case 1 -> rows[0].pr() == pr && rows[0].sha().equals(sha)
                      ? Result.success(Option.some(rows[0]))
                      : AcceptsError.Protocol.protocol("a row for " + rows[0].pr() + " at " + rows[0].sha() + ", not the key asked").result();
            default -> AcceptsError.Protocol.protocol(rows.length + " rows for one key").result();
        };
    }
}
