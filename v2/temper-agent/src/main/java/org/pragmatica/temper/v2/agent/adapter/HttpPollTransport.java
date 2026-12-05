package org.pragmatica.temper.v2.agent.adapter;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.FaultPoint;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.agent.entry.PollTransport;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;

import static org.pragmatica.lang.Result.success;


/// `POST /agent/v1/poll` (design 5.1) over `java.net.http`: the poll body as JSON, the key in `X-API-Key` (MARKED GUESS: the
/// header's name; the design says only "one Terra API key per agent"), `200` is the answer, `410` is the retired epoch, `401` is
/// the rejected key (its own failure, which the runner alarms on), anything else, and any failure to talk, is a failure of this poll.
/// No failure text carries the key, a header or a response body.
/// The fault point `POLL_ANSWERED` sits between the controller's reply (its transaction, the compare-and-set of IB1 step 2,
/// is done) and the reading of that reply.
public sealed interface HttpPollTransport {
    String ROUTE = "/agent/v1/poll";
    String KEY_HEADER = "X-API-Key";
    Duration TIMEOUT = Duration.ofSeconds(10);

    static PollTransport httpPollTransport(HttpClient client, URI controller, AgentKey key, FaultHook hooks) {
        var mapper = ProtocolJson.mapper();

        return body -> exchange(client, mapper, controller.resolve(ROUTE), key, hooks, body);
    }

    private static Result<PollReply> exchange(HttpClient client,
                                              JsonMapper mapper,
                                              URI route,
                                              AgentKey key,
                                              FaultHook hooks,
                                              PollBody body) {
        return mapper.writeAsString(body)
                     .mapError(cause -> AgentError.BadAnswer.badAnswer(cause.message()))
                     .flatMap(json -> request(route, key, json))
                     .flatMap(request -> send(client, request))
                     .map(response -> hooks.at(FaultPoint.POLL_ANSWERED, response))
                     .flatMap(response -> reply(mapper, response));
    }

    private static Result<HttpRequest> request(URI route, AgentKey key, String json) {
        return Result.lift(noAnswer(),
                           (ThrowingFn0<HttpRequest>)() -> HttpRequest.newBuilder(route)
                                                                      .timeout(TIMEOUT)
                                                                      .header("Content-Type", "application/json")
                                                                      .header(KEY_HEADER,
                                                                              key.value())
                                                                      .POST(BodyPublishers.ofString(json))
                                                                      .build());
    }

    private static Result<HttpResponse<String>> send(HttpClient client, HttpRequest request) {
        return Result.lift(noAnswer(),
                           (ThrowingFn0<HttpResponse<String>>)() -> client.send(request, BodyHandlers.ofString()));
    }

    private static Result<PollReply> reply(JsonMapper mapper, HttpResponse<String> response) {
        return switch (response.statusCode()) {
            case 200 -> mapper.readString(response.body(), AnswerBody.class).map(PollReply::answered).mapError(cause -> AgentError.BadAnswer.badAnswer(cause.message()));
            case 410 -> success(PollReply.retired());
            case 401 -> AgentError.KeyRejected.keyRejected(response.statusCode()).result();
            default -> AgentError.Refused.refused(response.statusCode()).result();
        };
    }

    private static Fn1<Cause, Throwable> noAnswer() {
        return thrown -> AgentError.NoAnswer.noAnswer(Causes.fromThrowable(thrown).message());
    }

    record unused() implements HttpPollTransport {}
}
