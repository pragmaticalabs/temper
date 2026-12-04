package org.pragmatica.temper.v2.cli.adapter;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.type.TypeToken;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;


/// The CLI's one wire client: the controller's routes over `java.net.http`, the key in `X-API-Key` (G2). A read ends in a
/// `ReadFailure`: the controller not reached (no connection, a timeout, any status but 200 and the refused key) is `Unreachable`,
/// a refused key (401, 403) is `Auth` (31), and a 200 body this CLI cannot read (not JSON, an unknown verdict name) is
/// `Protocol` (32). MARKED GUESS: a 404 or a 5xx is `Unreachable`, not a verdict; the wire has no API version field yet, so the
/// "unknown version" of 32 is an unreadable body.
public record ControllerClient(String baseUrl, String key, Duration timeout, HttpClient http) implements Reads {
    private static final TypeToken<List<AlarmServedRead>> ALARMS = new TypeToken<List<AlarmServedRead>>() {};

    public static ControllerClient controllerClient(String baseUrl, String key, Duration timeout) {
        return new ControllerClient(baseUrl,
                                    key,
                                    timeout,
                                    HttpClient.newBuilder().connectTimeout(timeout).build());
    }

    @Override
    public Result<TicketReading> ticket(String ticketId) {
        return get("/api/v1/tickets/" + ticketId).flatMap(ControllerClient::readingOf);
    }

    @Override
    public Result<List<String>> alarms() {
        return get("/api/v1/alarms").flatMap(ControllerClient::alarmIds);
    }

    /// The body with the open alarms beside it (G7). A failed body stays a failure and reads no alarms; a failed alarms read
    /// leaves them unknown and the body stands.
    public <T> Result<Answered<T>> answered(Result<T> body) {
        return body.map(value -> Answered.answered(value, alarms().fold(_ -> Option.<List<String>> none(), Option::some)));
    }

    private Result<String> get(String path) {
        return Result.lift(cause -> ReadFailure.Unreachable.unreachable(cause.toString()),
                           (ThrowingFn0<HttpResponse<String>>)() -> send(path))
                     .flatMap(ControllerClient::bodyOf);
    }

    private HttpResponse<String> send(String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                                 .timeout(timeout)
                                 .header("X-API-Key", key)
                                 .GET()
                                 .build();

        return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static Result<String> bodyOf(HttpResponse<String> response) {
        return switch (response.statusCode()) {
            case 200 -> Result.success(response.body());
            case 401, 403 -> ReadFailure.Auth.auth("the controller refused the key (" + response.statusCode() + ")").result();
            default -> ReadFailure.Unreachable.unreachable("the controller answered " + response.statusCode()).result();
        };
    }

    private static Result<TicketReading> readingOf(String body) {
        return ProtocolJson.mapper()
                           .readString(body, TicketServedRead.class)
                           .mapError(cause -> ReadFailure.Protocol.protocol(cause.message()))
                           .flatMap(ControllerClient::readingFrom);
    }

    private static Result<TicketReading> readingFrom(TicketServedRead served) {
        return recordHash(served.record()).map(hash -> TicketReading.ticketReading(served.verdict(),
                                                                                   served.record()
                                                                                         .flatMap(TicketRecord::endedAt),
                                                                                   hash));
    }

    /// SHA-256 of the record's own JSON as the protocol's mapper writes it, the form the controller hashes (G8).
    private static Result<Option<String>> recordHash(Option<TicketRecord> record) {
        return record.fold(() -> Result.success(Option.<String> none()),
                           found -> ProtocolJson.mapper()
                                                .writeAsString(found)
                                                .flatMap(ControllerClient::sha256)
                                                .map(Option::some));
    }

    private static Result<String> sha256(String text) {
        return Result.lift(cause -> ReadFailure.Protocol.protocol(cause.toString()),
                           (ThrowingFn0<String>)() -> HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))));
    }

    private static Result<List<String>> alarmIds(String body) {
        return ProtocolJson.mapper()
                           .readString(body, ALARMS)
                           .mapError(cause -> ReadFailure.Protocol.protocol(cause.message()))
                           .map(served -> served.stream()
                                                .map(AlarmServedRead::id)
                                                .toList());
    }
}
