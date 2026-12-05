package org.pragmatica.temper.v2.temperd.gate;

import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.utils.Causes;


/// The failures of the Gate slice, each also the HTTP answer it names.
public sealed interface GateError extends HttpError {
    /// The 400 of a request part that is no accept key or no accept post: the sha, the pull request, or the body.
    record BadRequest(String field, String reason, String message) implements GateError {
        static final Fn2<BadRequest, String, String> FACTORY = Causes.forTwoValues("Bad %s: %s", BadRequest::new);

        public static BadRequest badRequest(String field, String reason) {
            return FACTORY.apply(field, reason);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.BAD_REQUEST;
        }
    }

    /// The 403 of a caller whose key carries none of the route's roles (G3), answered by the handler before the slice reads or writes.
    record Forbidden(String route, String message) implements GateError {
        static final Fn1<Forbidden, String> FACTORY = Causes.forOneValue("No role of this key may call %s",
                                                                         Forbidden::new);

        public static Forbidden forbidden(String route) {
            return FACTORY.apply(route);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.FORBIDDEN;
        }
    }

    /// The answer of a post that did not write: `200` (the same verdict was already stored) or `409` (another verdict was). The message
    /// is the answer as JSON, so the caller reads the stored row from it as it does from a `201`.
    record Answered(HttpStatus status, String message) implements GateError {
        public static Answered answered(HttpStatus status, String json) {
            return new Answered(status, json);
        }

        /// The problem detail of an error is its origin's client text, so the stored row travels as the origin of this answer.
        @Override
        public Option<Cause> source() {
            return Option.some(Causes.cause(message));
        }
    }
}
