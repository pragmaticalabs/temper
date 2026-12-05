package org.pragmatica.temper.v2.agent.upload;

import java.time.Duration;
import java.util.function.Consumer;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.TicketBytes;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// Package RP-A item 9, the agent's half of `PUT /agent/v1/records/<id>` (design 1005, IB4): the record goes out as the bytes of
/// `record.json` as they are on the disk (`TicketBytes`, never parsed and written again), with the bounded archive beside it.
/// `201` and `200` are the controller's storage and mark the ticket uploaded (only then may an ack delete the buffer, `AckHandler`).
/// A failure to talk, `408`, `429` and `5xx` are tried again, `ATTEMPTS` times in all with a doubling wait; every other status
/// (`409` included) and every upload over its bounds is a refusal: it is not retried, the buffer is kept and `upload-refused` is
/// raised. Running out of attempts on a status or a failure that heals raises nothing: the next poll cycle calls `upload` again.
public record RecordUploader(TicketBytes files,
                             UploadBuffer buffer,
                             RecordTransport transport,
                             Consumer<Alarm> alarms,
                             Fn1<Result<Unit>, Duration> sleeper) {
    public static final int ATTEMPTS = 3;
    private static final int STORED = 201;
    private static final int REPEATED = 200;
    private static final int REQUEST_TIMEOUT = 408;
    private static final int TOO_MANY = 429;

    public RecordUploader(TicketBytes files,
                          UploadBuffer buffer,
                          RecordTransport transport,
                          Consumer<Alarm> alarms,
                          Fn1<Result<Unit>, Duration> sleeper) {
        this.files = files;
        this.buffer = buffer;
        this.transport = transport;
        this.alarms = alarms;
        this.sleeper = sleeper;
        Components.nonNull(this);
    }

    public static RecordUploader recordUploader(TicketBytes files,
                                                UploadBuffer buffer,
                                                RecordTransport transport,
                                                Consumer<Alarm> alarms,
                                                Fn1<Result<Unit>, Duration> sleeper) {
        return new RecordUploader(files, buffer, transport, alarms, sleeper);
    }

    /// The bytes of the record and its archive, read once: every attempt puts the same ones.
    private record Parcel(byte[] record, RecordArchive archive) {
        static Parcel parcel(byte[] record, RecordArchive archive) {
            return new Parcel(record, archive);
        }
    }

    /// Uploads the ticket's sealed record: a success is the controller's `201` or `200`, with the ticket marked uploaded.
    public Result<Unit> upload(TicketId id) {
        return parcel(id).flatMap(parcel -> deliver(id, parcel, 1))
                     .onFailure(cause -> alarmOf(cause).onPresent(alarms));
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

    private Result<RecordArchive> archiveOf(TicketId id) {
        return textOf(id, UploadPaths.LOG_TAIL).flatMap(tail -> archiveOf(id, tail));
    }

    private Result<RecordArchive> archiveOf(TicketId id, String tail) {
        return textOf(id, UploadPaths.REPORTS).flatMap(reports -> RecordArchive.recordArchive(id, tail, reports));
    }

    private Result<String> textOf(TicketId id, String file) {
        return files.find(id, file)
                    .map(found -> found.or(""));
    }

    private Result<Unit> deliver(TicketId id, Parcel parcel, int attempt) {
        return transport.put(id,
                             parcel.record(),
                             parcel.archive())
                        .fold(cause -> failed(id, parcel, attempt, cause),
                              status -> answered(id, parcel, attempt, status));
    }

    private Result<Unit> failed(TicketId id, Parcel parcel, int attempt, Cause cause) {
        return cause instanceof UploadError.Unreachable
               ? again(id, parcel, attempt, cause)
               : cause.result();
    }

    private Result<Unit> answered(TicketId id, Parcel parcel, int attempt, int status) {
        return switch (status) {
            case STORED, REPEATED -> buffer.markUploaded(id);
            case REQUEST_TIMEOUT, TOO_MANY -> again(id, parcel, attempt, unreachable(id, status));
            default -> status >= 500
                       ? again(id, parcel, attempt, unreachable(id, status))
                       : UploadError.Refused.refused(id.value(), status).result();
        };
    }

    private Result<Unit> again(TicketId id, Parcel parcel, int attempt, Cause last) {
        return attempt >= ATTEMPTS
               ? last.result()
               : sleeper.apply(waitBefore(attempt + 1))
                        .flatMap(slept -> deliver(id, parcel, attempt + 1));
    }

    private static Duration waitBefore(int attempt) {
        return Duration.ofSeconds(1L << (attempt - 2));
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
