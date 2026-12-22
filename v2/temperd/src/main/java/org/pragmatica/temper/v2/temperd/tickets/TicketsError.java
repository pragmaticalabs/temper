package org.pragmatica.temper.v2.temperd.tickets;

import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The failures of the Tickets slice itself; the failures of the controller core and of the protocol keep their own types and
/// are given their status by [TicketsRoutes]. Each one here is also the HTTP answer it names.
public sealed interface TicketsError extends HttpError {
    /// The 404 of a ticket id no row has: the id stays a component of the cause.
    record NoSuchTicket(TicketId id, String message) implements TicketsError {
        static final Fn1<NoSuchTicket, TicketId> FACTORY = Causes.forOneValue("No ticket %s", NoSuchTicket::new);

        public static NoSuchTicket noSuchTicket(TicketId id) {
            return FACTORY.apply(id);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.NOT_FOUND;
        }
    }

    /// The 409 of a cancel that would have to write a `tickets` row this release cannot decode (#556).
    record UnreadableTicket(String id, String message) implements TicketsError {
        static final Fn1<UnreadableTicket, String> FACTORY = Causes.forOneValue("Unreadable ticket row, not changed: %s",
                                                                                UnreadableTicket::new);

        public static UnreadableTicket unreadableTicket(String id) {
            return FACTORY.apply(id);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.CONFLICT;
        }

        /// The router renders only an error's origin as the problem detail, so the text that names the ticket travels as the origin.
        @Override
        public Option<Cause> source() {
            return Option.some(Causes.cause(message));
        }
    }

    /// The 405 of a POST on a ticket path that is not the cancel route: no route of the slice rewrites or re-submits a ticket there.
    record MethodNotAllowed(String path, String message) implements TicketsError {
        static final Fn1<MethodNotAllowed, String> FACTORY = Causes.forOneValue("POST %s is not a route: a ticket is cancelled by POST .../cancel, submitted by POST /api/v1/tickets",
                                                                                MethodNotAllowed::new);

        public static MethodNotAllowed methodNotAllowed(String path) {
            return FACTORY.apply(path);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.METHOD_NOT_ALLOWED;
        }
    }

    /// The 400 of a request part that is not what the route reads (a lane, a state, a host name, a time, a version).
    record BadRequest(String field, String reason, String message) implements TicketsError {
        static final Fn2<BadRequest, String, String> FACTORY = Causes.forTwoValues("Bad %s: %s", BadRequest::new);

        public static BadRequest badRequest(String field, String reason) {
            return FACTORY.apply(field, reason);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.BAD_REQUEST;
        }
    }

    /// The 422 of a submit whose source is a sha256 the blob store does not hold: upload it first (`POST /api/v1/sources`).
    record NoSuchSource(String sha256, String message) implements TicketsError {
        static final Fn1<NoSuchSource, String> FACTORY = Causes.forOneValue("No source %s in the blob store",
                                                                            NoSuchSource::new);

        public static NoSuchSource noSuchSource(String sha256) {
            return FACTORY.apply(sha256);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.UNPROCESSABLE_ENTITY;
        }
    }
}
