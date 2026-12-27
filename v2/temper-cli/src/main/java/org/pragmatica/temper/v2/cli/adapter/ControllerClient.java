package org.pragmatica.temper.v2.cli.adapter;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.type.TypeToken;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.Wire;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.link.ControllerLink;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;


/// The CLI's one wire client: the controller's routes over `java.net.http`, the key in `X-API-Key` (G2). A read ends in a
/// `ReadFailure`: a connection failure or timeout is `Unreachable`, every status goes through the one table `ReadFailure.ofStatus`
/// (C-S5M-WAIT), and a 200 body this CLI cannot read (not JSON, an unknown verdict name) is `Protocol` (32). MARKED GUESS: the
/// wire has no API version field yet, so the "unknown version" of 32 is an unreadable body.
public record ControllerClient(String baseUrl, String key, Duration timeout, HttpClient http) implements Reads, Wire {
    private static final String UNREADABLE = "UNREADABLE";
    private static final String REPORTS = "<reports>\n";

    private static final TypeToken<List<AlarmServedRead>> ALARMS = new TypeToken<List<AlarmServedRead>>() {};

    public static ControllerClient controllerClient(ControllerLink link, String key, Duration timeout) {
        return new ControllerClient(link.url().toString(),
                                    key,
                                    timeout,
                                    link.client(timeout));
    }

    @Override
    public Result<TicketReading> ticket(String ticketId) {
        return show(ticketId).flatMap(ControllerClient::readingOf);
    }

    @Override
    public Result<String> show(String ticketId) {
        return get("/api/v1/tickets/" + segment(ticketId));
    }

    @Override
    public Result<String> queue(Option<String> host, Option<String> state, Option<String> since) {
        return get("/api/v1/tickets" + query(List.of(pair("host", host), pair("state", state), pair("since", since))));
    }

    /// The list route's query: the given parts in order, `?` before the first and `&` between; none given is the bare path.
    private static String query(List<Option<String>> parts) {
        var joined = parts.stream().flatMap(Option::stream).collect(Collectors.joining("&"));

        return joined.isEmpty()
               ? ""
               : "?" + joined;
    }

    private static Option<String> pair(String name, Option<String> value) {
        return value.map(raw -> name + "=" + segment(raw));
    }

    @Override
    public Result<String> lane(String lane) {
        return get("/api/v1/tickets?lane=" + segment(lane));
    }

    @Override
    public Result<String> hosts() {
        return get("/api/v1/hosts");
    }

    @Override
    public Result<String> alarmsServed() {
        return get("/api/v1/alarms");
    }

    /// The log route has its own status table (delta-log-laneclose 1.4), not `ReadFailure.ofStatus`'s: 200 is the body as served; 404, 409 and
    /// 410 are the controller's answer and end like a refusal (30) naming its reason; 500 is a broken record chain, the error code (32)
    /// with the reason, and not the retried `Unreachable` every other route reads a 5xx as. MARKED GUESS (G2): the code numbers are
    /// the table's own (30 as `Missing`, 32 as `Protocol`), the design leaves them to #214. Every other status goes through `ofStatus`.
    @Override
    public Result<String> log(String ticketId) {
        return exchange(request("/api/v1/tickets/" + segment(ticketId) + "/log", "GET")).flatMap(ControllerClient::logAnswer);
    }

    /// The reports lie in the log's archive, so the route answers by the same status table.
    @Override
    public Result<String> reports(String ticketId) {
        return exchange(request("/api/v1/tickets/" + segment(ticketId) + "/reports",
                                "GET")).flatMap(ControllerClient::logAnswer)
                       .flatMap(ControllerClient::reportsDocument);
    }

    @Override
    public Result<String> cancel(String ticketId, String lane) {
        return send(request("/api/v1/tickets/" + segment(ticketId) + "/cancel?lane=" + segment(lane), "POST"));
    }

    @Override
    public Result<String> booking(String mode, String cause) {
        return post("/api/v1/admin/booking/" + segment(mode) + "?cause=" + segment(cause),
                    "application/json",
                    BodyPublishers.noBody());
    }

    @Override
    public Result<String> overbook(String host, String percent, Option<String> jobs, String cause) {
        return exchange(posting("/api/v1/hosts/" + segment(host)
                               + "/overbook?percent=" + segment(percent) + jobs.map(count -> "&jobs=" + segment(count))
                                                                               .or("")
                               + "&cause=" + segment(cause),
                                "application/json",
                                BodyPublishers.noBody())).flatMap(ControllerClient::overbookAnswer);
    }

    @Override
    public Result<String> smallSlot(String host, String set, String cause) {
        return exchange(posting("/api/v1/hosts/" + segment(host)
                               + "/small-slot?set=" + segment(set)
                               + "&cause=" + segment(cause),
                                "application/json",
                                BodyPublishers.noBody())).flatMap(ControllerClient::overbookAnswer);
    }

    @Override
    public Result<String> memoryLimit(String host, String gib, String cause) {
        return exchange(posting("/api/v1/hosts/" + segment(host)
                               + "/memory-limit?gib=" + segment(gib)
                               + "&cause=" + segment(cause),
                                "application/json",
                                BodyPublishers.noBody())).flatMap(ControllerClient::overbookAnswer);
    }

    /// `POST /api/v1/hosts/{h}/{verb}` for an act that takes no value; the answer is its outcome.
    Result<String> hostAct(String host, String verb, String cause) {
        return exchange(posting("/api/v1/hosts/" + segment(host) + "/" + verb + "?cause=" + segment(cause),
                                "application/json",
                                BodyPublishers.noBody())).flatMap(ControllerClient::overbookAnswer)
                       .flatMap(ControllerClient::outcome);
    }

    private static Result<String> outcome(String body) {
        return ProtocolJson.mapper()
                           .readString(body, Outcome.class)
                           .mapError(cause -> ReadFailure.Protocol.protocol("answer to an act",
                                                                            cause.message()))
                           .map(Outcome::outcome);
    }

    /// What this client reads of the answer to an act.
    private record Outcome(String outcome) {}

    @Override
    public Result<String> repos() {
        return get("/api/v1/repos");
    }

    @Override
    public Result<String> addRepo(String name, String url, String cause) {
        return exchange(posting("/api/v1/admin/repos/add?name=" + segment(name)
                               + "&url=" + segment(url)
                               + "&cause=" + segment(cause),
                                "application/json",
                                BodyPublishers.noBody())).flatMap(ControllerClient::overbookAnswer);
    }

    @Override
    public Result<String> removeRepo(String name, String cause) {
        return exchange(posting("/api/v1/admin/repos/remove?name=" + segment(name) + "&cause=" + segment(cause),
                                "application/json",
                                BodyPublishers.noBody())).flatMap(ControllerClient::overbookAnswer);
    }

    @Override
    public Result<String> upload(byte[] bundle) {
        return post("/api/v1/sources", "application/octet-stream", BodyPublishers.ofByteArray(bundle));
    }

    @Override
    public Result<String> submit(String body) {
        return post("/api/v1/tickets", "application/json", BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    }

    @Override
    public Result<List<String>> alarms() {
        return alarmsServed().flatMap(ControllerClient::alarmIds);
    }

    /// The body with the open alarms beside it (G7). A failed body stays a failure and reads no alarms; a failed alarms read
    /// leaves them unknown and the body stands.
    public <T> Result<Answered<T>> answered(Result<T> body) {
        return body.map(value -> Answered.answered(value, alarms().fold(_ -> Option.<List<String>> none(), Option::some)));
    }

    private Result<String> get(String path) {
        return send(request(path, "GET"));
    }

    private Result<String> send(HttpRequest request) {
        return exchange(request).flatMap(response -> served(response, request));
    }

    /// A write (`POST` with a body): `400` and `422` are the controller refusing what was sent (usage, 30, its text kept), `413` is
    /// a bundle above the 64 MiB cap (usage, 30); every other status goes through the one table `ReadFailure.ofStatus`.
    private Result<String> post(String path, String contentType, BodyPublisher body) {
        var request = posting(path, contentType, body);

        return exchange(request).flatMap(response -> written(response, request));
    }

    private HttpRequest posting(String path, String contentType, BodyPublisher body) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path))
                          .timeout(timeout)
                          .header("X-API-Key", key)
                          .header("Content-Type", contentType)
                          .POST(body)
                          .build();
    }

    private Result<HttpResponse<String>> exchange(HttpRequest request) {
        return Result.lift(cause -> ReadFailure.Unreachable.unreachable(0, cause.toString()),
                           (ThrowingFn0<HttpResponse<String>>)() -> http.send(request,
                                                                              HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)));
    }

    private static Result<String> served(HttpResponse<String> response, HttpRequest request) {
        return ReadFailure.ofStatus(response.statusCode(),
                                    request.uri().getRawPath())
                          .map(_ -> response.body());
    }

    private static Result<String> written(HttpResponse<String> response, HttpRequest request) {
        return switch (response.statusCode()) {
            case 400, 422 -> Refusal.usage("the controller refused the request (" + response.statusCode() + "): " + response.body().strip()).result();
            case 413 -> Refusal.usage("the controller refused the bundle (413): it is above the 64 MiB cap").result();
            default -> served(response, request);
        };
    }

    private static Result<String> logAnswer(HttpResponse<String> response) {
        return switch (response.statusCode()) {
            case 200 -> Result.success(response.body());
            case 404, 409, 410 -> Refusal.usage(reasonOf(response.body())).result();
            case 500 -> ReadFailure.Protocol.protocol("log", reasonOf(response.body())).result();
            default -> ReadFailure.ofStatus(response.statusCode(),
                                            response.request().uri().getRawPath()).map(_ -> response.body());
        };
    }

    /// A controller older than the route answers it 200 with another resource's body: that is no document, and never "nothing failed". A run without reports has an empty one.
    private static Result<String> reportsDocument(String body) {
        return body.isEmpty() || body.startsWith(REPORTS)
               ? Result.success(body)
               : ReadFailure.Protocol.protocol("reports", "the controller has no reports route").result();
    }

    /// O-1224: a refused overbooking (its values, an unknown host, a host below the floor or retired) says why, in the controller's words.
    private static Result<String> overbookAnswer(HttpResponse<String> response) {
        return switch (response.statusCode()) {
            case 400, 404, 409 -> Refusal.usage(reasonOf(response.body())).result();
            default -> served(response, response.request());
        };
    }

    /// The reason of an error answer: the `detail` (or `message`) of its problem JSON, else the body as it came.
    private static String reasonOf(String body) {
        return ProtocolJson.mapper()
                           .readString(body, Problem.class)
                           .fold(_ -> body.strip(),
                                 problem -> problem.detail()
                                                   .fold(() -> problem.message()
                                                                      .or(body.strip()),
                                                         detail -> detail));
    }

    /// The members of an error answer's JSON this client reads; the mapper ignores every other member.
    private record Problem(Option<String> detail, Option<String> message) {}

    private HttpRequest request(String path, String method) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path))
                          .timeout(timeout)
                          .header("X-API-Key", key)
                          .method(method,
                                  HttpRequest.BodyPublishers.noBody())
                          .build();
    }

    /// One path segment or query value, percent-encoded (a ticket id is the caller's text, never trusted into a path).
    static String segment(String raw) {
        return URLEncoder.encode(raw, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static Result<TicketReading> readingOf(String body) {
        return ProtocolJson.mapper()
                           .readString(body, TicketServedRead.class)
                           .mapError(cause -> ReadFailure.Protocol.protocol("ticket body",
                                                                            cause.message()))
                           .flatMap(ControllerClient::readingFrom);
    }

    private static Result<TicketReading> readingFrom(TicketServedRead served) {
        if (served.state().filter(UNREADABLE::equals).isPresent()) {
            return Result.success(TicketReading.unreadableTicket());
        }

        return recordHash(served.record()).map(hash -> TicketReading.ticketReading(served.verdict(),
                                                                                   served.record()
                                                                                         .flatMap(TicketRecord::endedAt),
                                                                                   hash,
                                                                                   served.original()
                                                                                         .map(_ -> served.id())));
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
        return Result.lift(cause -> ReadFailure.Protocol.protocol("record hash", cause.toString()),
                           (ThrowingFn0<String>)() -> HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))));
    }

    private static Result<List<String>> alarmIds(String body) {
        return ProtocolJson.mapper()
                           .readString(body, ALARMS)
                           .mapError(cause -> ReadFailure.Protocol.protocol("alarms body",
                                                                            cause.message()))
                           .map(served -> served.stream()
                                                .map(AlarmServedRead::id)
                                                .toList());
    }

    /// v302 N2: the key is never printed.
    @Override
    public String toString() {
        return "ControllerClient[baseUrl=" + baseUrl + ", key=<redacted>, timeout=" + timeout + "]";
    }
}
