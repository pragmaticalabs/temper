package org.pragmatica.temper.v2.temperd.tickets;

import java.time.Instant;

import org.pragmatica.http.HttpStatus;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.utils.Causes;


/// The answers of the log route that are not the log (delta-log-laneclose 1.3, Invariant G): each one is the HTTP answer it names, and its
/// message is the reason the client reads: it holds only the state, a timestamp or the failed check, never a path or a row.
/// A plain [Cause], not an `HttpError`: the router renders an `HttpError` as its bare status text, so [TicketsRoutes#errors] gives the
/// status (`status().with(cause)`) and the message reaches the client (the way `SubmitRefused` does, 34351f882).
public sealed interface TicketLogError extends Cause {
    /// The HTTP status of each answer of the table: one arm per member, so a new answer does not compile until its status is named.
    default HttpStatus status() {
        return switch (this) {
            case Fixed.UNKNOWN_TICKET -> HttpStatus.NOT_FOUND;
            case NoRecord _ -> HttpStatus.NOT_FOUND;
            case NotIngested _ -> HttpStatus.CONFLICT;
            case LogExpired _ -> HttpStatus.GONE;
            case Fixed.ARCHIVE_MISSING, Fixed.ARCHIVE_CORRUPT -> HttpStatus.INTERNAL_SERVER_ERROR;
            case RecordChainBroken _ -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    /// Row 2: the controller sealed the ticket itself, so no agent record, and no log, exists.
    record NoRecord(String state, String message) implements TicketLogError {
        static final Fn1<NoRecord, String> FACTORY = Causes.forOneValue("no-record(%s)", NoRecord::new);

        public static NoRecord noRecord(String state) {
            return FACTORY.apply(state);
        }
    }

    /// Row 3: the ticket has not been ingested, so its record is not stored yet.
    record NotIngested(String state, String message) implements TicketLogError {
        static final Fn1<NotIngested, String> FACTORY = Causes.forOneValue("not-ingested(%s)", NotIngested::new);

        public static NotIngested notIngested(String state) {
            return FACTORY.apply(state);
        }
    }

    /// Row 4c: retention expired the archive at `expiredAt`.
    record LogExpired(Instant expiredAt, String message) implements TicketLogError {
        static final Fn1<LogExpired, Instant> FACTORY = Causes.forOneValue("log-expired(%s)", LogExpired::new);

        public static LogExpired logExpired(Instant expiredAt) {
            return FACTORY.apply(expiredAt);
        }
    }

    /// Rows 4a and 4f: the chain from the ticket to its log does not hold; `reason` names the failed check.
    record RecordChainBroken(String reason, String message) implements TicketLogError {
        static final Fn1<RecordChainBroken, String> FACTORY = Causes.forOneValue("record-chain-broken(%s)",
                                                                                 RecordChainBroken::new);

        public static RecordChainBroken recordChainBroken(String reason) {
            return FACTORY.apply(reason);
        }
    }

    /// The answers whose reason is fixed text: row 1 (no ticket has this id), row 4d (the record names an archive and no row holds it, and
    /// retention did not remove it) and row 4e (the stored archive is not the one the record names).
    enum Fixed implements TicketLogError {
        UNKNOWN_TICKET("unknown-ticket"),
        ARCHIVE_MISSING("archive-missing"),
        ARCHIVE_CORRUPT("archive-corrupt");
        private final String message;
        Fixed(String message) {
            this.message = message;
        }
        @Override
        public String message() {
            return message;
        }
    }
}
