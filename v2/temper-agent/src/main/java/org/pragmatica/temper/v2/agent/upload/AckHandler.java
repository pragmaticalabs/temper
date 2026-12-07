package org.pragmatica.temper.v2.agent.upload;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.entry.AnswerExtras;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// Package RP-A item 10d, the answer's `acks[]` (design 505-516: the agent deletes its buffer on the ack): for a ticket this host sealed
/// AND was told is stored (`uploaded`, set only on a `201` or `200`), the buffer's files go in `DELETE_ORDER`: the durable marker
/// (`record.durable`) before the record (a marker whose record is gone fails the poll's `sealed` list, `SealedHashes`) and the `uploaded`
/// mark last. The cleanup is resumable from a stop after any removal (C-V233-R1): a ticket with its `uploaded` mark and no archive
/// is a cleanup begun and not finished, and the next answer, with an ack for it or without one (the controller stops acking a ticket once
/// its record is gone from the `sealed` list), completes it. At every such point the `sealed` list reads and an upload of the ticket is
/// neither a failure nor an alarm (`AckCleanupResumableTest`, one case per removal). An ack for any other ticket (not on this host,
/// sealed but not uploaded, already deleted) deletes nothing and is logged: the controller's statement alone never removes a record
/// the controller was not seen to store. One ticket that cannot be cleaned does not stop the others; the failure is returned and the
/// next answer repeats the removal (it is repeatable).
public record AckHandler(UploadBuffer buffer, Consumer<String> log) implements AnswerExtras {
    /// The archive first (the cleanup has begun once it is gone), the book's files next, the durable marker, `record.json`, and the
    /// `uploaded` mark last (it is what says the cleanup is unfinished). Public: the collector reads it, a ticket is acknowledged when NONE of these files is in its directory (`GcTickets`).
    public static final List<String> DELETE_ORDER = List.of(UploadPaths.ARCHIVE,
                                                            UploadPaths.LOG_TAIL,
                                                            UploadPaths.REPORTS,
                                                            BookPaths.ACCEPT,
                                                            BookPaths.GRANT,
                                                            BookPaths.DURABLE,
                                                            BookPaths.SEALED,
                                                            UploadPaths.UPLOADED);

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

    /// First the cleanups a stop interrupted, then the acks of this answer.
    public Result<Unit> acknowledge(List<TicketId> acks) {
        return Result.allOf(Stream.concat(Stream.of(resumed()),
                                          acks.stream().map(this::acknowledged)).toList()).mapToUnit();
    }

    private Result<Unit> resumed() {
        return buffer.cleaning()
                     .flatMap(ids -> Result.allOf(ids.stream().map(id -> removeFrom(id, DELETE_ORDER)).toList()))
                     .mapToUnit();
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
