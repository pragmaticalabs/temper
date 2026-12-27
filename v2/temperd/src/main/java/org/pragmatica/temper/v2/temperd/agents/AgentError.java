package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.utils.Causes;


/// The refusals of a builder's key or enrolment, each the HTTP answer it names. None says which part did not match.
public sealed interface AgentError extends HttpError {
    /// The router renders only an error's origin as the problem detail, so the text travels as the origin.
    @Override
    default Option<Cause> source() {
        return Option.some(Causes.cause(message()));
    }

    /// The 401 of a missing key, of a text that is no key, and of a key no builder has.
    record UnknownKey(String message) implements AgentError {
        static final UnknownKey INSTANCE = new UnknownKey("The request carries no valid builder key");

        public static UnknownKey unknownKey() {
            return INSTANCE;
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.UNAUTHORIZED;
        }
    }

    /// The 410 of a retired builder's key.
    record RetiredHost(String message) implements AgentError {
        static final RetiredHost INSTANCE = new RetiredHost("The host is retired");

        public static RetiredHost retiredHost() {
            return INSTANCE;
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.GONE;
        }
    }

    /// The 403 of an enrolment code that opens nothing.
    record CodeRefused(String message) implements AgentError {
        static final CodeRefused INSTANCE = new CodeRefused("The enrolment code is unknown, used or expired");

        public static CodeRefused codeRefused() {
            return INSTANCE;
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.FORBIDDEN;
        }
    }

    /// The 400 of a body that is no enrolment; the text never quotes the body, which can hold a code.
    record BadEnrolment(String message) implements AgentError {
        static final BadEnrolment INSTANCE = new BadEnrolment("The body is no enrolment: {\"code\", \"key_sha256\"}");

        public static BadEnrolment badEnrolment() {
            return INSTANCE;
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.BAD_REQUEST;
        }
    }
}
