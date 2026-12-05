package org.pragmatica.temper.v2.agent.upload;

import java.util.List;
import java.util.function.Consumer;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.entry.AnswerExtras;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// Package RP-A item 10d, the answer's `acks[]` (design 505-516: the agent deletes its buffer on the ack): for a ticket this host
/// sealed AND was told is stored (`uploaded`, set only on a `201` or `200`), the buffer's files go, `record.json` LAST, so a
/// crash in between leaves a sealed ticket (it stays out of the book) and never a book entry without its record. The durable marker
/// (`record.durable`) goes just before the record: a marker whose record is gone fails the poll's `sealed` list (`SealedHashes`), while
/// a record without its marker is a ticket the seal confirms again, uploads again (a `200`) and acks again, so the crash window heals. An ack for any
/// other ticket (not on this host, sealed but not uploaded, already deleted) deletes nothing and is logged: the controller's
/// statement alone never removes a record the controller was not seen to store. One ack that cannot be applied does not stop the
/// others; the failure is returned and the next answer repeats the ack (the removal is repeatable).
public record AckHandler(UploadBuffer buffer, Consumer<String> log) implements AnswerExtras {
    /// The archive first, the book's files next, the marks, and `record.json` last.
    static final List<String> DELETE_ORDER = List.of(UploadPaths.ARCHIVE,
                                                     UploadPaths.LOG_TAIL,
                                                     UploadPaths.REPORTS,
                                                     BookPaths.ACCEPT,
                                                     BookPaths.GRANT,
                                                     UploadPaths.UPLOADED,
                                                     BookPaths.DURABLE,
                                                     BookPaths.SEALED);

    public AckHandler(UploadBuffer buffer, Consumer<String> log) {
        this.buffer = buffer;
        this.log = log;
        Components.nonNull(this);
    }

    public static AckHandler ackHandler(UploadBuffer buffer, Consumer<String> log) {
        return new AckHandler(buffer, log);
    }

    @Override
    public Result<Unit> apply(AnswerBody answer) {
        return acknowledge(answer.acks());
    }

    public Result<Unit> acknowledge(List<TicketId> acks) {
        return Result.allOf(acks.stream().map(this::acknowledged).toList()).mapToUnit();
    }

    private Result<Unit> acknowledged(TicketId id) {
        return buffer.uploaded(id)
                     .flatMap(uploaded -> uploaded
                                          ? removeFrom(id, DELETE_ORDER)
                                          : ignored(id));
    }

    private Result<Unit> removeFrom(TicketId id, List<String> files) {
        return files.isEmpty()
               ? success(unit())
               : buffer.remove(id,
                               files.getFirst())
                       .flatMap(removed -> removeFrom(id,
                                                      files.subList(1,
                                                                    files.size())));
    }

    private Result<Unit> ignored(TicketId id) {
        return success(unit()).onSuccess(done -> log.accept("Ack for ticket " + id.value()
                                                           + " ignored: this host did not upload its record, nothing deleted"));
    }
}
