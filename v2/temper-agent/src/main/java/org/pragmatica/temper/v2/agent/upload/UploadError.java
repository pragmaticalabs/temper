package org.pragmatica.temper.v2.agent.upload;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// Why a record upload or an acknowledgement does not complete. None names a key, a header or a response body: a ticket, a status,
/// a reason from the JDK.
public sealed interface UploadError extends Cause {
    /// The controller answered with a status that is no storage (every refusal but `409`, which is `NotYetStated` or `TicketSealed`): the record stays in the buffer.
    record Refused(String ticket, String status, String message) implements UploadError {
        public Refused(String ticket, String status, String message) {
            this.ticket = ticket;
            this.status = status;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<Refused, String, String> FACTORY = Causes.forTwoValues("The controller refused the record of ticket %s with status %s; it stays in the buffer",
                                                                                Refused::new);

        public static Refused refused(String ticket, int status) {
            return FACTORY.apply(ticket, Integer.toString(status));
        }
    }

    /// No answer, or one that heals (`408`, `429`, `5xx`): worth another attempt, and the buffer is kept either way.
    record Unreachable(String ticket, String reason, String message) implements UploadError {
        public Unreachable(String ticket, String reason, String message) {
            this.ticket = ticket;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<Unreachable, String, String> FACTORY = Causes.forTwoValues("The record of ticket %s did not reach the controller: %s",
                                                                                    Unreachable::new);

        public static Unreachable unreachable(String ticket, String reason) {
            return FACTORY.apply(ticket, reason);
        }
    }

    /// A ticket with no `record.json`: there is nothing sealed to upload.
    record NoRecord(String ticket, String message) implements UploadError {
        public NoRecord(String ticket, String message) {
            this.ticket = ticket;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NoRecord, String> FACTORY = Causes.forOneValue("Ticket %s has no record.json to upload",
                                                                        NoRecord::new);

        public static NoRecord noRecord(String ticket) {
            return FACTORY.apply(ticket);
        }
    }

    /// A `409` for a record the poll may not have stated yet (the order PUT, then poll): the controller refuses a record whose hash H it
    /// was not given, and the next poll gives it. Nothing the agent does before that poll changes the answer, so the call ends with this
    /// cause (no attempt spent, no alarm: the controller raises `upload-refused` itself for a refusal that lasts) and the buffer is kept
    /// for the next poll cycle's upload.
    record NotYetStated(String ticket, String message) implements UploadError {
        public NotYetStated(String ticket, String message) {
            this.ticket = ticket;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NotYetStated, String> FACTORY = Causes.forOneValue("The controller answered 409 for the record of ticket %s: its hash may not be stated yet; it stays in the buffer for the next poll cycle",
                                                                            NotYetStated::new);

        public static NotYetStated notYetStated(String ticket) {
            return FACTORY.apply(ticket);
        }
    }

    /// A `409` that names the reason `ticket-sealed` (#453): the controller sealed the ticket (`LOST(host-unsealed)`, a cancel, a verdict) before its record arrived, and a sealed ticket takes no record, now or
    /// later. Unlike `NotYetStated` it never heals, so the worker stops sending the record, raises `upload-refused` and moves the local copy (`record.json` and `archive.tar` of the ticket's directory) to the agent's quarantine, where it is kept
    /// until the quarantine's retention ends.
    record TicketSealed(String ticket, String message) implements UploadError {
        public TicketSealed(String ticket, String message) {
            this.ticket = ticket;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<TicketSealed, String> FACTORY = Causes.forOneValue("The controller sealed ticket %s before its record arrived: the record will never be accepted and is not sent again; the local copy (record.json and archive.tar) is moved to the agent's quarantine directory and collected when its retention ends",
                                                                            TicketSealed::new);

        public static TicketSealed ticketSealed(String ticket) {
            return FACTORY.apply(ticket);
        }
    }

    /// A sealed ticket with no `archive.tar`: the record names an archive the agent no longer holds, so there is nothing to upload.
    record NoArchive(String ticket, String message) implements UploadError {
        public NoArchive(String ticket, String message) {
            this.ticket = ticket;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NoArchive, String> FACTORY = Causes.forOneValue("Ticket %s has no archive.tar to upload",
                                                                         NoArchive::new);

        public static NoArchive noArchive(String ticket) {
            return FACTORY.apply(ticket);
        }
    }

    /// An upload over the design's bounds (`RecordBound.STORED_LIMIT`, the record and the archive together): the controller would refuse it, so it is not sent.
    record TooLarge(String ticket, String detail, String message) implements UploadError {
        public TooLarge(String ticket, String detail, String message) {
            this.ticket = ticket;
            this.detail = detail;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<TooLarge, String, String> FACTORY = Causes.forTwoValues("The upload of ticket %s is over its bound: %s",
                                                                                 TooLarge::new);

        public static TooLarge tooLarge(String ticket, String part, long bytes) {
            return FACTORY.apply(ticket, part + " is " + bytes + " bytes");
        }
    }
}
