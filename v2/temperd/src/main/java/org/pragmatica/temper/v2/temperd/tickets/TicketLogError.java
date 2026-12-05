package org.pragmatica.temper.v2.temperd.tickets;

import java.time.Instant;

import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.utils.Causes;


/// The answers of the log route that are not the log (delta-log-laneclose 1.3, Invariant G): each one is the HTTP answer it names, and its
/// message is the reason the client reads: it holds only the state, a timestamp or the failed check, never a path or a row.
public sealed interface TicketLogError extends HttpError {
    /// The client body carries the reason itself: HttpError's default is the bare status text, and these messages are the answer.
    @Override
    default String clientMessage() {
        return message();
    }

    /// Row 1: no ticket has this id.
    record UnknownTicket(String message) implements TicketLogError {
        public static UnknownTicket unknownTicket() {
            return new UnknownTicket("unknown-ticket");
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.NOT_FOUND;
        }
    }

    /// Row 2: the controller sealed the ticket itself, so no agent record, and no log, exists.
    record NoRecord(String state, String message) implements TicketLogError {
        static final Fn1<NoRecord, String> FACTORY = Causes.forOneValue("no-record(%s)", NoRecord::new);

        public static NoRecord noRecord(String state) {
            return FACTORY.apply(state);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.NOT_FOUND;
        }
    }

    /// Row 3: the ticket has not been ingested, so its record is not stored yet.
    record NotIngested(String state, String message) implements TicketLogError {
        static final Fn1<NotIngested, String> FACTORY = Causes.forOneValue("not-ingested(%s)", NotIngested::new);

        public static NotIngested notIngested(String state) {
            return FACTORY.apply(state);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.CONFLICT;
        }
    }

    /// Row 4c: retention expired the archive at `expiredAt`.
    record LogExpired(Instant expiredAt, String message) implements TicketLogError {
        static final Fn1<LogExpired, Instant> FACTORY = Causes.forOneValue("log-expired(%s)", LogExpired::new);

        public static LogExpired logExpired(Instant expiredAt) {
            return FACTORY.apply(expiredAt);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.GONE;
        }
    }

    /// Rows 4a and 4f: the chain from the ticket to its log does not hold; `reason` names the failed check.
    record RecordChainBroken(String reason, String message) implements TicketLogError {
        static final Fn1<RecordChainBroken, String> FACTORY = Causes.forOneValue("record-chain-broken(%s)",
                                                                                 RecordChainBroken::new);

        public static RecordChainBroken recordChainBroken(String reason) {
            return FACTORY.apply(reason);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.INTERNAL_SERVER_ERROR;
        }
    }

    /// Row 4d: the record names an archive and no row holds it, and retention did not remove it.
    record ArchiveMissing(String message) implements TicketLogError {
        public static ArchiveMissing archiveMissing() {
            return new ArchiveMissing("archive-missing");
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.INTERNAL_SERVER_ERROR;
        }
    }

    /// Row 4e: the stored archive is not the one the record names.
    record ArchiveCorrupt(String message) implements TicketLogError {
        public static ArchiveCorrupt archiveCorrupt() {
            return new ArchiveCorrupt("archive-corrupt");
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.INTERNAL_SERVER_ERROR;
        }
    }
}
