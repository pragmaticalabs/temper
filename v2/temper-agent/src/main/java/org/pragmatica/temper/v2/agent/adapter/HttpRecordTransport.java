package org.pragmatica.temper.v2.agent.adapter;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.upload.RecordAnswer;
import org.pragmatica.temper.v2.agent.upload.RecordTransport;
import org.pragmatica.temper.v2.agent.upload.UploadError;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.ConflictReason;
import org.pragmatica.temper.v2.protocol.record.RecordBound;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// `PUT /agent/v1/records/<id>` (design 1005) over `java.net.http`: the key in `X-API-Key` (as the poll's), the status is the answer
/// (every status is a success of the call; only a failure to talk is `Unreachable`, the key and the response body never in its text). A `409` also carries the reason its problem `detail` names (`ConflictReason`, #453).
/// The body is `{"record_b64": base64(the file's bytes), "archive_b64": base64(the tar's bytes)}` (lead decision, RP wire: the record
/// travels as opaque bytes, so the controller hashes, stores and returns exactly the file whose sha256 is the sealed hash; an embedded
/// JSON record would be parsed and written again on the way. delta-log-laneclose §1.1 changes the archive's part of it: the ingest
/// checks sha256 and tar form of the archive against the record's `archive` field, so the archive travels as the tar's own bytes, not
/// as two strings. MARKED GUESS: the member name `archive_b64`). Nothing is parsed here. The record and the archive together are at
/// most `RecordBound.STORED_LIMIT` bytes (design 1005, C-RPAB-BOUND: the bytes the controller stores, counted before the encoding, the
/// quantity the controller counts after decoding); a pair over it is never sent.
public sealed interface HttpRecordTransport {
    String ROUTE = "/agent/v1/records/";
    String KEY_HEADER = "X-API-Key";
    Duration TIMEOUT = Duration.ofSeconds(30);
    int CONFLICT = 409;

    static RecordTransport httpRecordTransport(HttpClient client, URI controller, AgentKey key) {
        return httpRecordTransport(client, controller, key, TIMEOUT);
    }

    /// The transport whose one call is bounded by `timeout` (production: `TIMEOUT`; a test of the upload worker's bound gives a short one).
    static RecordTransport httpRecordTransport(HttpClient client, URI controller, AgentKey key, Duration timeout) {
        return (id, record, archive) -> body(id, record, archive).flatMap(body -> request(controller.resolve(ROUTE + id.value()),
                                                                                          key,
                                                                                          body,
                                                                                          id,
                                                                                          timeout))
                                            .flatMap(request -> send(client, request, id));
    }

    /// The body's bytes: the record's own bytes and the archive's own bytes, each in base64.
    static Result<byte[]> body(TicketId id, byte[] record, byte[] archive) {
        var size = (long) record.length + archive.length;

        return Verify.ensure(size,
                             total -> total <= RecordBound.STORED_LIMIT,
                             UploadError.TooLarge.tooLarge(id.value(),
                                                           "body",
                                                           size))
                     .map(total -> framed(record, archive));
    }

    private static byte[] framed(byte[] record, byte[] archive) {
        return bytes("{\"" + RecordBound.RECORD_FIELD
                    + "\":\"" + Base64.getEncoder().encodeToString(record)
                    + "\",\"" + RecordBound.ARCHIVE_FIELD
                    + "\":\"" + Base64.getEncoder().encodeToString(archive)
                    + "\"}");
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static Result<HttpRequest> request(URI route, AgentKey key, byte[] body, TicketId id, Duration timeout) {
        return Result.lift(unreachable(id),
                           (ThrowingFn0<HttpRequest>)() -> HttpRequest.newBuilder(route)
                                                                      .timeout(timeout)
                                                                      .header("Content-Type", "application/json")
                                                                      .header(KEY_HEADER,
                                                                              key.value())
                                                                      .PUT(BodyPublishers.ofByteArray(body))
                                                                      .build());
    }

    private static Result<RecordAnswer> send(HttpClient client, HttpRequest request, TicketId id) {
        return Result.lift(unreachable(id),
                           (ThrowingFn0<HttpResponse<String>>)() -> client.send(request,
                                                                                BodyHandlers.ofString()))
                     .map(HttpRecordTransport::answer);
    }

    /// The status, and for a `409` the reason its problem `detail` names (#453). A body that is no problem, or a `detail` that is no `ConflictReason`
    /// (an older controller's `Conflict`, a refusal's own text), names none: the `409` then reads as it did before the reason existed.
    private static RecordAnswer answer(HttpResponse<String> response) {
        return response.statusCode() == CONFLICT
               ? RecordAnswer.recordAnswer(CONFLICT, reasonOf(response.body()))
               : RecordAnswer.recordAnswer(response.statusCode());
    }

    private static Option<ConflictReason> reasonOf(String body) {
        return ProtocolJson.mapper()
                           .readString(body, Problem.class)
                           .option()
                           .flatMap(Problem::detail)
                           .flatMap(detail -> ConflictReason.conflictReason(detail).option());
    }

    /// The part of a problem body this transport reads: the `detail`.
    record Problem(Option<String> detail) {}

    private static Fn1<Cause, Throwable> unreachable(TicketId id) {
        return thrown -> UploadError.Unreachable.unreachable(id.value(),
                                                             Causes.fromThrowable(thrown).message());
    }

    record unused() implements HttpRecordTransport {}
}
