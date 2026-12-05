package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.aether.resource.db.Sql;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.slice.annotation.Slice;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;


/// The Agents slice (design 11.1, `/agent/v1/`): the poll, the records upload and the blob store (`sources`). A slice reads rows, calls the core (`PollRound`) and writes
/// rows in ONE transaction; every rule lives in `temper-controller`. The wire bodies are the protocol's JSON, carried as text
/// through the slice boundary: the routes ([AgentsRoutes]) cannot hand a generated codec the protocol's types.
@Slice
public interface Agents {
    /// The poll of host `host` (the name of the agent key, MARKED GUESS) with the raw JSON `body`.
    record PollRequest(String host, String body) {
        public static PollRequest pollRequest(String host, String body) {
            return new PollRequest(host, body);
        }
    }

    /// The answer: an HTTP `status` and its JSON `body`. `410` (the host is retired) and `400` (the body is no poll) are positive
    /// statements, so they are replies; a database failure is a failure of the call.
    record PollReply(int status, String body) {
        public static final int OK = 200;
        public static final int BAD_REQUEST = 400;
        public static final int GONE = 410;

        public static PollReply pollReply(int status, String body) {
            return new PollReply(status, body);
        }

        public static PollReply ok(String body) {
            return new PollReply(OK, body);
        }

        public static PollReply badRequest(String message) {
            return new PollReply(BAD_REQUEST, message);
        }

        public static PollReply gone() {
            return new PollReply(GONE, "The host is retired");
        }
    }

    /// The upload of the record `id` by host `host` (the name of the agent key, MARKED GUESS), the upload body ([UploadBody], JSON) as `body`.
    record RecordRequest(String host, String id, String body) {
        public static RecordRequest recordRequest(String host, String id, String body) {
            return new RecordRequest(host, id, body);
        }
    }

    /// C-S3-ARCHIVE and RP-B, the body of `PUT records/<id>`: the record's file bytes, opaque, as base64 (`record_b64`), and beside
    /// them the bounded archive (log tail and test-report XML). The wire shape (the protocol names none) is
    /// `{"record_b64": "...", "archive": {"log_tail": "...", "reports": "..."}}`, the archive absent when the agent has none. The record
    /// travels as bytes so that the hash the agent stated is over the very bytes the controller stores, whatever encoder wrote them.
    record UploadBody(String recordB64, Option<ArchiveBody> archive) {
        public static UploadBody uploadBody(String recordB64, Option<ArchiveBody> archive) {
            return new UploadBody(recordB64, archive);
        }
    }

    /// The archive of an upload as sent: the tail of the unit's log and the test-report XML, both text.
    record ArchiveBody(String logTail, String reports) {
        public static ArchiveBody archiveBody(String logTail, String reports) {
            return new ArchiveBody(logTail, reports);
        }
    }

    /// IB4's answer: `201` stored, `200` the same hash already stored, `409` not the lease holder (a revoked or never-held epoch) or a
    /// second hash (the first stays), `410` the host is retired, `404` no such ticket, `400` the body is no record of this host and id,
    /// `413` the archive is over its bounds (C-S3-ARCHIVE).
    /// Each is a positive statement, so each is a reply; a database failure is a failure of the call.
    record RecordReply(int status, String body) {
        public static final int STORED = 201;
        public static final int REPEATED = 200;
        public static final int BAD_REQUEST = 400;
        public static final int NOT_FOUND = 404;
        public static final int CONFLICT = 409;
        public static final int TOO_LARGE = 413;
        public static final int GONE = 410;

        public static RecordReply recordReply(int status, String body) {
            return new RecordReply(status, body);
        }

        public static RecordReply stored(String hash) {
            return new RecordReply(STORED, hash);
        }

        public static RecordReply repeated(String hash) {
            return new RecordReply(REPEATED, hash);
        }

        public static RecordReply badRequest(String message) {
            return new RecordReply(BAD_REQUEST, message);
        }

        public static RecordReply notFound(String message) {
            return new RecordReply(NOT_FOUND, message);
        }

        public static RecordReply conflict(String message) {
            return new RecordReply(CONFLICT, message);
        }

        public static RecordReply tooLarge(String message) {
            return new RecordReply(TOO_LARGE, message);
        }

        public static RecordReply gone() {
            return new RecordReply(GONE, "The host is retired");
        }
    }

    /// The bytes of a blob to ingest; the controller computes the `sha256` (TK2).
    record StoreRequest(byte[] content) {
        public static StoreRequest storeRequest(byte[] content) {
            return new StoreRequest(content);
        }
    }

    /// The blob `sha256` (lower-case hex) to fetch.
    record SourceRequest(String sha256) {
        public static SourceRequest sourceRequest(String sha256) {
            return new SourceRequest(sha256);
        }
    }

    /// The record of ticket `id` to read back (RP-B 14b).
    record RecordFetch(String id) {
        public static RecordFetch recordFetch(String id) {
            return new RecordFetch(id);
        }
    }

    /// A stored record as it is read back: `sha256` is the hash it was stored with, `record` the exact text that hash covers, `logTail`
    /// and `reports` the archive.
    record RecordServed(String sha256, String record, String logTail, String reports) {
        public static RecordServed recordServed(String sha256, String record, String logTail, String reports) {
            return new RecordServed(sha256, record, logTail, reports);
        }
    }

    /// The stored bytes of one blob.
    record Source(byte[] content) {
        public static Source source(byte[] content) {
            return new Source(content);
        }
    }

    Promise<PollReply> poll(PollRequest request);
    Promise<RecordReply> upload(RecordRequest request);
    /// Stores the blob (the same bytes twice are one row) and answers its `sha256`.
    Promise<String> store(StoreRequest request);
    /// The blob, or none when no row has that `sha256`.
    Promise<Option<Source>> source(SourceRequest request);
    /// The stored record with its hash and archive, or none when the ticket has no stored record.
    Promise<Option<RecordServed>> record(RecordFetch request);

    /// The slice over Postgres: every operation is one transaction or one statement of its own class.
    record agents(SqlConnector connector) implements Agents {
        @Override
        public Promise<PollReply> poll(PollRequest request) {
            return PollTransaction.poll(connector, request);
        }

        @Override
        public Promise<RecordReply> upload(RecordRequest request) {
            return RecordTransaction.upload(connector, request);
        }

        @Override
        public Promise<String> store(StoreRequest request) {
            return BlobStore.store(connector, request);
        }

        @Override
        public Promise<Option<Source>> source(SourceRequest request) {
            return BlobStore.source(connector, request);
        }

        @Override
        public Promise<Option<RecordServed>> record(RecordFetch request) {
            return RecordRead.record(connector, request);
        }
    }

    static Agents agents(@Sql SqlConnector connector) {
        return new agents(connector);
    }
}
