package org.pragmatica.temper.v2.temperd.admin;

import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.utils.Causes;


/// The failures of the Admin slice itself; the failures of the controller core (a host transition the state does not allow, a
/// ticket already sealed) keep their own types and are given their status by [AdminRoutes]. Each one here is also the HTTP answer it
/// names.
public sealed interface AdminError extends HttpError {
    /// The 400 of a request part that is not what the route reads: a missing or unknown `cause` (A1, L5: refused before any write),
    /// a key the call does not name, a host name, a ticket id, a lane, a priority.
    record BadRequest(String field, String reason, String message) implements AdminError {
        static final Fn2<BadRequest, String, String> FACTORY = Causes.forTwoValues("Bad %s: %s", BadRequest::new);

        public static BadRequest badRequest(String field, String reason) {
            return FACTORY.apply(field, reason);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.BAD_REQUEST;
        }

        /// The router renders only an error's origin as the problem detail, so the text the CLI prints travels as the origin.
        @Override
        public Option<Cause> source() {
            return Option.some(Causes.cause(message));
        }
    }

    /// The 404 of a host name no `hosts` row has.
    record NoSuchHost(String host, String message) implements AdminError {
        static final Fn1<NoSuchHost, String> FACTORY = Causes.forOneValue("No host %s", NoSuchHost::new);

        public static NoSuchHost noSuchHost(String host) {
            return FACTORY.apply(host);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.NOT_FOUND;
        }

        /// The router renders only an error's origin as the problem detail, so the text the CLI prints travels as the origin.
        @Override
        public Option<Cause> source() {
            return Option.some(Causes.cause(message));
        }
    }

    /// The 404 of a repository the controller does not list.
    record NoSuchRepo(String name, String message) implements AdminError {
        static final Fn1<NoSuchRepo, String> FACTORY = Causes.forOneValue("No repository %s is listed", NoSuchRepo::new);

        public static NoSuchRepo noSuchRepo(String name) {
            return FACTORY.apply(name);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.NOT_FOUND;
        }

        /// The router renders only an error's origin as the problem detail, so the text the CLI prints travels as the origin.
        @Override
        public Option<Cause> source() {
            return Option.some(Causes.cause(message));
        }
    }

    /// The 404 of a ticket id no row has.
    record NoSuchTicket(String id, String message) implements AdminError {
        static final Fn1<NoSuchTicket, String> FACTORY = Causes.forOneValue("No ticket %s", NoSuchTicket::new);

        public static NoSuchTicket noSuchTicket(String id) {
            return FACTORY.apply(id);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.NOT_FOUND;
        }
    }

    /// The 409 of an act that would have to write a `tickets` row this release cannot decode (#556).
    record UnreadableTicket(String ids, String message) implements AdminError {
        static final Fn1<UnreadableTicket, String> FACTORY = Causes.forOneValue("Unreadable ticket row, not changed: %s",
                                                                                UnreadableTicket::new);

        public static UnreadableTicket unreadableTicket(String ids) {
            return FACTORY.apply(ids);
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

    record SmallSlotBelowFloor(String host, Long bytes, String message) implements AdminError {
        static final Fn2<SmallSlotBelowFloor, String, Long> FACTORY = Causes.forTwoValues("Host %s has %s bytes for jobs: below 20 GiB",
                                                                                          SmallSlotBelowFloor::new);

        public static SmallSlotBelowFloor smallSlotBelowFloor(String host, long bytes) {
            return FACTORY.apply(host, bytes);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.CONFLICT;
        }

        @Override
        public Option<Cause> source() {
            return Option.some(Causes.cause(message));
        }
    }
}
