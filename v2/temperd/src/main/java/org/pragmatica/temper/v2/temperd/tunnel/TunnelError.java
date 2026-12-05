package org.pragmatica.temper.v2.temperd.tunnel;

import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.utils.Causes;


/// The failures of the Tunnel slice itself; a post that is no tunnel event keeps the core's own type and is given its status by
/// [TunnelRoutes]. Each one here is also the HTTP answer it names.
public sealed interface TunnelError extends HttpError {
    /// The 400 of a request part that is not what the route reads: a host name that is no host name.
    record BadRequest(String field, String reason, String message) implements TunnelError {
        static final Fn2<BadRequest, String, String> FACTORY = Causes.forTwoValues("Bad %s: %s", BadRequest::new);

        public static BadRequest badRequest(String field, String reason) {
            return FACTORY.apply(field, reason);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.BAD_REQUEST;
        }
    }

    /// The 404 of a host name no `hosts` row has.
    record NoSuchHost(String host, String message) implements TunnelError {
        static final Fn1<NoSuchHost, String> FACTORY = Causes.forOneValue("No host %s", NoSuchHost::new);

        public static NoSuchHost noSuchHost(String host) {
            return FACTORY.apply(host);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.NOT_FOUND;
        }
    }
}
