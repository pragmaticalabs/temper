package org.pragmatica.temper.v2.agent.upload;

import java.util.function.Consumer;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.ConflictReason;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// Package RP-A item 9, the agent's half of `PUT /agent/v1/records/<id>` (design 1005, IB4): the record goes out as the bytes of
/// `record.json` as they are on the disk (`TicketBytes`, never parsed and written again), with `archive.tar` beside it, the bytes the
/// seal kept and the record's `archive.sha256` names (the 2 MiB log bound is the seal's, `ArchiveTars`; this class sends what it finds).
/// `201` and `200` are the controller's storage and mark the ticket uploaded (only then may an ack delete the buffer, `AckHandler`).
/// ONE bounded attempt per call (C-V241-R1 item 1: the transport's timeout is `HttpRecordTransport.TIMEOUT`, 30 s, so the upload worker's queue drains): a failure to talk, `408`, `429` and `5xx` end the call as `Unreachable`, with no wait and no retry in it,
/// and the next poll's upload is the retry. A `409` is the order
/// PUT-before-poll (the poll has not yet stated the record's hash): the call ends without an attempt spent and without an alarm, the
/// buffer is kept, and the next poll cycle's upload is the retry. A `409` that names the reason `ticket-sealed` (#453) ends as `TicketSealed`: that one never heals,
/// and a `409` that names no reason (an older controller) is still the order PUT-before-poll. Every other status and every upload over its bound is a refusal:
/// it is not retried, the buffer is kept and `upload-refused` is raised. The next poll cycle calls `upload` again.
public record RecordUploader(TicketBytes files,
                             UploadBuffer buffer,
                             RecordTransport transport,
                             Consumer<Alarm> alarms) {
    private static final int STORED = 201;
    private static final int REPEATED = 200;
    private static final int REQUEST_TIMEOUT = 408;
    private static final int TOO_MANY = 429;
    private static final int CONFLICT = 409;

    public RecordUploader(TicketBytes files, UploadBuffer buffer, RecordTransport transport, Consumer<Alarm> alarms) {
        this.files = files;
        this.buffer = buffer;
        this.transport = transport;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public static RecordUploader recordUploader(TicketBytes files,
                                                UploadBuffer buffer,
                                                RecordTransport transport,
                                                Consumer<Alarm> alarms) {
        return new RecordUploader(files, buffer, transport, alarms);
    }

    /// The bytes of the record and its archive, read once: every attempt puts the same ones.
    private record Parcel(byte[] record, byte[] archive) {
        static Parcel parcel(byte[] record, byte[] archive) {
            return new Parcel(record, archive);
        }
    }

    /// Uploads the ticket's sealed record: a success is the controller's `201` or `200`, with the ticket marked uploaded.
    public Result<Unit> upload(TicketId id) {
        return buffer.uploaded(id)
                     .flatMap(stored -> stored
                                        ? storedAlready(id)
                                        : sent(id))
                     .onFailure(cause -> alarmOf(cause).onPresent(alarms));
    }

    /// A ticket the controller has stored whose archive is gone is a cleanup the ack began (`AckHandler`): there is nothing to send and
    /// nothing missing. With its archive still there, the record is sent again, as before (a `200`).
    private Result<Unit> storedAlready(TicketId id) {
        return files.findBytes(id, UploadPaths.ARCHIVE)
                    .flatMap(found -> found.isPresent()
                                      ? sent(id)
                                      : success(unit()));
    }

    private Result<Unit> sent(TicketId id) {
        return parcel(id).flatMap(parcel -> deliver(id, parcel));
    }

    /// In sequence, never `Result.all`: its composite cause would hide which refusal it was (`NoRecord`, `TooLarge`).
    private Result<Parcel> parcel(TicketId id) {
        return recordOf(id).flatMap(bytes -> parcelOf(id, bytes));
    }

    private Result<Parcel> parcelOf(TicketId id, byte[] bytes) {
        return archiveOf(id).map(archive -> Parcel.parcel(bytes, archive));
    }

    private Result<byte[]> recordOf(TicketId id) {
        return files.findBytes(id, BookPaths.SEALED)
                    .flatMap(found -> found.toResult(UploadError.NoRecord.noRecord(id.value())));
    }

    private Result<byte[]> archiveOf(TicketId id) {
        return files.findBytes(id, UploadPaths.ARCHIVE)
                    .flatMap(found -> found.toResult(UploadError.NoArchive.noArchive(id.value())));
    }

    private Result<Unit> deliver(TicketId id, Parcel parcel) {
        return transport.put(id,
                             parcel.record(),
                             parcel.archive())
                        .flatMap(answer -> answered(id, answer));
    }

    private Result<Unit> answered(TicketId id, RecordAnswer answer) {
        var status = answer.status();

        return switch (status) {
            case STORED, REPEATED -> buffer.markUploaded(id);
            case CONFLICT -> conflict(id, answer).result();
            case REQUEST_TIMEOUT, TOO_MANY -> unreachable(id, status).result();
            default -> status >= 500
                       ? unreachable(id, status).result()
                       : UploadError.Refused.refused(id.value(), status).result();
        };
    }

    /// A `409` that names a sealed ticket never heals (#453); every other one, naming no reason (an older controller) or naming `not-stated`, is the order PUT-before-poll.
    private static Cause conflict(TicketId id, RecordAnswer answer) {
        return answer.reason()
                     .map(ConflictReason.TICKET_SEALED::equals)
                     .or(false)
               ? UploadError.TicketSealed.ticketSealed(id.value())
               : UploadError.NotYetStated.notYetStated(id.value());
    }

    private static Cause unreachable(TicketId id, int status) {
        return UploadError.Unreachable.unreachable(id.value(), "status " + status);
    }

    private static Option<Alarm> alarmOf(Cause cause) {
        return cause instanceof UploadError.Refused || cause instanceof UploadError.TooLarge
               ? some(Alarm.UPLOAD_REFUSED)
               : none();
    }
}
