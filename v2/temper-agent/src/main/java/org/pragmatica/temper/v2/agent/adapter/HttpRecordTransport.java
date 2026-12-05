package org.pragmatica.temper.v2.agent.adapter;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.upload.RecordArchive;
import org.pragmatica.temper.v2.agent.upload.RecordTransport;
import org.pragmatica.temper.v2.agent.upload.UploadError;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// `PUT /agent/v1/records/<id>` (design 1005) over `java.net.http`: the key in `X-API-Key` (as the poll's), the status is the answer
/// (every status is a success of the call; only a failure to talk is `Unreachable`, the key and the response body never in its text).
/// The body is `{"record_b64": base64(the file's bytes), "archive": {"log_tail": "...", "reports": "..."}}` (lead decision, RP wire:
/// the record travels as opaque bytes, so the controller hashes, stores and returns exactly the file whose sha256 is the sealed
/// hash; an embedded JSON record would be parsed and written again on the way). The record is never parsed here. The record, the log
/// tail and the reports together are at most 16 MiB (design 1005), counted before the encoding; a body over it is never sent.
public sealed interface HttpRecordTransport {
    String ROUTE = "/agent/v1/records/";
    String KEY_HEADER = "X-API-Key";
    Duration TIMEOUT = Duration.ofSeconds(60);
    long BODY_LIMIT = 16L<< 20;

    static RecordTransport httpRecordTransport(HttpClient client, URI controller, AgentKey key) {
        var mapper = ProtocolJson.mapper();

        return (id, record, archive) -> body(mapper, id, record, archive).flatMap(body -> request(controller.resolve(ROUTE + id.value()),
                                                                                                  key,
                                                                                                  body,
                                                                                                  id))
                                            .flatMap(request -> send(client, request, id));
    }

    /// The body's bytes: the record's own bytes in base64, the archive's two strings JSON-escaped.
    static Result<byte[]> body(JsonMapper mapper, TicketId id, byte[] record, RecordArchive archive) {
        var size = record.length + archive.size();

        return Verify.ensure(size,
                             total -> total <= BODY_LIMIT,
                             UploadError.TooLarge.tooLarge(id.value(),
                                                           "body",
                                                           size))
                     .flatMap(total -> framed(mapper, record, archive));
    }

    private static Result<byte[]> framed(JsonMapper mapper, byte[] record, RecordArchive archive) {
        return Result.all(mapper.writeAsString(archive.logTail()),
                          mapper.writeAsString(archive.reports()))
                     .map((tail, reports) -> framed(record, tail, reports));
    }

    private static byte[] framed(byte[] record, String tail, String reports) {
        return bytes("{\"record_b64\":\"" + Base64.getEncoder().encodeToString(record)
                    + "\",\"archive\":{\"log_tail\":" + tail
                    + ",\"reports\":" + reports
                    + "}}");
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static Result<HttpRequest> request(URI route, AgentKey key, byte[] body, TicketId id) {
        return Result.lift(unreachable(id),
                           (ThrowingFn0<HttpRequest>)() -> HttpRequest.newBuilder(route)
                                                                      .timeout(TIMEOUT)
                                                                      .header("Content-Type", "application/json")
                                                                      .header(KEY_HEADER,
                                                                              key.value())
                                                                      .PUT(BodyPublishers.ofByteArray(body))
                                                                      .build());
    }

    private static Result<Integer> send(HttpClient client, HttpRequest request, TicketId id) {
        return Result.lift(unreachable(id),
                           (ThrowingFn0<Integer>)() -> client.send(request,
                                                                   BodyHandlers.discarding())
                                                             .statusCode());
    }

    private static Fn1<Cause, Throwable> unreachable(TicketId id) {
        return thrown -> UploadError.Unreachable.unreachable(id.value(),
                                                             Causes.fromThrowable(thrown).message());
    }

    record unused() implements HttpRecordTransport {}
}
