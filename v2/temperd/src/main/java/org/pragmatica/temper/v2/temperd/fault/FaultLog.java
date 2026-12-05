package org.pragmatica.temper.v2.temperd.fault;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.pragmatica.aether.http.adapter.ErrorMapper;
import org.pragmatica.aether.http.adapter.SliceRouter;
import org.pragmatica.aether.http.handler.HttpRequestContext;
import org.pragmatica.aether.http.handler.HttpResponseData;
import org.pragmatica.aether.http.adapter.RouteDecorator;
import org.pragmatica.http.routing.Route;
import org.pragmatica.http.routing.RouteMountMode;
import org.pragmatica.http.routing.RouteSource;
import org.pragmatica.http.routing.SliceVersionRegistry;
import org.pragmatica.http.routing.VersioningMetricsSink;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Contract;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.controller.Alarm;


/// The one place temperd writes its journal lines (CTO C-V210-ACCEPT, the pre-rehearsal log gate): every `5xx` the router of a route
/// factory answers and every alarm it serves is written to stderr, which is the unit's journal under systemd, whatever the logging
/// configuration of the process says. The frozen Terra router already logs a `5xx` at WARN through SLF4J; that line lives and dies with the
/// third-party logger's name, level and config, and carries no temperd tag, so this one is written next to it, not instead of it
/// (MARKED GUESS: in production both appear; settle by `journalctl -u temperd` after one forced fault).
///
/// - [#router]: the only way a temperd route factory builds its router. The router it returns answers exactly as the frozen one does and
///   writes `temperd 5xx: <METHOD> <path> status=<code> requestId=<id> cause=<message>` for every answer of `500` or above, the cause
///   being the one the route's handler failed with (a response serialization failure, or a failure Result carried by a successful promise,
///   has no handler cause: the line says so). A handler that throws synchronously is lifted: the line is written with the exception as
///   the cause and the request is answered `500`, instead of the exception reaching the server. A router promise that itself fails is
///   passed on as it is (the server answers it) and written with `status=unanswered` (MARKED GUESS: the server answers it `5xx`; settle by
///   reading `AppHttpServer` for the status of a failed router promise).
/// - [#alarms]: the only way an alarm list is served; writes `temperd alarm open: <alarm>` for each open alarm of the list it passes on.
///   Alarms are computed on each read (§9), so a line is written per read of an open alarm (MARKED GUESS: a poller reading every few
///   seconds repeats it; settle by the rehearsal's real poll rate before adding a first-seen set).
///
/// Every line is ONE line: [#write] renders every control character of the whole line (C0, DEL, C1 including U+0085, U+2028, U+2029) as
/// a visible escape (`\n`, `\r`, `\t`, else a backslash, `u` and four hex digits), so a decoded request path or an agent's alarm name cannot forge a second line.
///
/// **Stated limit (frozen Terra router, not fixed here):** a `5xx` the Terra server writes without calling the router never reaches this
/// class: the draining `503` (admission refuses before routing), the route-not-ready `503`, the missing-local-router `500`, the forwarding
/// `503` and the remote-forward `504`, and the transient or other failure answers of the server itself. Terra logs some of them through
/// its own logger; temperd writes no line for them, because the router object is the only seam temperd owns.
///
/// The architecture rule `FaultGate` keeps every route factory and alarm list on this class.
public interface FaultLog {
    String FAULT_MARK = "temperd 5xx: ";
    String ALARM_MARK = "temperd alarm open: ";

    String NO_HANDLER_CAUSE = "none noted from the route handler's failed promise (a response serialization failure, or a failure Result carried by a successful promise): see the SliceRouter WARN line with this requestId";

    String UNANSWERED = "unanswered";
    String THROWN_BODY = "Internal Server Error";

    /// A router that answers as `SliceRouter.sliceRouter(routes, errors, json, mountMode)` and writes every `5xx` it answers.
    static SliceRouter router(RouteSource routes, ErrorMapper errors, JsonMapper json, RouteMountMode mountMode) {
        var causes = new ConcurrentHashMap<String, Cause>();
        var routed = SliceRouter.sliceRouter(routes, errors, json, mountMode).withInvocationCells(route -> noting(route,
                                                                                                                  causes));

        return faultRouter.faultRouter(routed, causes);
    }

    /// The open alarms, written one line each, passed on unchanged.
    static List<Alarm> alarms(List<Alarm> open) {
        open.forEach(alarm -> write(ALARM_MARK + alarm.text()));

        return open;
    }

    private static <T> Route<T> noting(Route<T> route, Map<String, Cause> causes) {
        return Route.route(route.method(),
                           route.path(),
                           request -> route.handler()
                                           .handle(request)
                                           .withFailure(cause -> causes.put(request.requestId(),
                                                                            cause)),
                           route.contentType(),
                           route.spacers(),
                           route.name(),
                           route.security(),
                           route.version(),
                           route.pathParamCount(),
                           route.spacerSlots(),
                           route.uploadSpec(),
                           route.successSpec());
    }

    private static boolean isServerFault(HttpResponseData response) {
        return response.statusCode() >= 500;
    }

    private static String faultLine(HttpRequestContext request, String status, Option<Cause> cause) {
        return FAULT_MARK + request.method()
             + " " + request.path()
             + " status=" + status
             + " requestId=" + request.requestId()
             + " cause=" + cause.map(FaultLog::oneLine)
                                .or(NO_HANDLER_CAUSE);
    }

    /// The cause's message with its chain on one line: a journal line is one line.
    private static String oneLine(Cause cause) {
        return cause.message()
                    .lines()
                    .map(String::strip)
                    .collect(Collectors.joining(" <- "));
    }

    /// The one write of a journal line: the whole line with its control characters made visible, so it is one line.
    @Contract
    private static void write(String line) {
        System.err.println(visible(line));
    }

    private static String visible(String line) {
        return line.codePoints()
                   .mapToObj(FaultLog::visible)
                   .collect(Collectors.joining());
    }

    private static String visible(int codePoint) {
        return switch (codePoint) {
            case '\n' -> "\\n";
            case '\r' -> "\\r";
            case '\t' -> "\\t";
            default -> isLineForging(codePoint)
                       ? "\\u%04X".formatted(codePoint)
                       : Character.toString(codePoint);
        };
    }

    private static boolean isLineForging(int codePoint) {
        return Character.isISOControl(codePoint) || Character.getType(codePoint) == Character.LINE_SEPARATOR || Character.getType(codePoint) == Character.PARAGRAPH_SEPARATOR;
    }

    record faultRouter(SliceRouter inner, Map<String, Cause> causes) implements SliceRouter {
        static faultRouter faultRouter(SliceRouter inner, Map<String, Cause> causes) {
            return new faultRouter(inner, causes);
        }

        @Override
        public Promise<HttpResponseData> handle(HttpRequestContext request) {
            return routed(request).withResult(result -> completed(request, result));
        }

        /// The inner router's promise; a synchronous throw (route lookup or handler) becomes the cause noted for the request and a `500`
        /// answer, so the exception never reaches the server.
        private Promise<HttpResponseData> routed(HttpRequestContext request) {
            return Result.lift(Causes::fromThrowable,
                               () -> inner.handle(request))
                         .fold(failure -> thrown(request, failure),
                               promise -> promise);
        }

        private Promise<HttpResponseData> thrown(HttpRequestContext request, Cause thrown) {
            return thrown.<HttpResponseData> promise()
                         .withFailure(cause -> causes.put(request.requestId(),
                                                          cause))
                         .recover(_ -> HttpResponseData.httpResponseData(500, THROWN_BODY));
        }

        /// The end of every request, whatever the path (answer of any status, failed inner promise, handled throw): takes the handler's cause
        /// of this request out of the map, so nothing is left behind, and writes the line for a server fault.
        @Contract
        private void completed(HttpRequestContext request, Result<HttpResponseData> result) {
            var cause = Option.option(causes.remove(request.requestId()));

            result.fold(failure -> Option.some(faultLine(request,
                                                         UNANSWERED,
                                                         Option.some(cause.or(failure)))),
                        response -> serverFault(request, response, cause))
                  .onPresent(FaultLog::write);
        }

        private static Option<String> serverFault(HttpRequestContext request,
                                                  HttpResponseData response,
                                                  Option<Cause> cause) {
            return Option.some(response)
                         .filter(FaultLog::isServerFault)
                         .map(fault -> faultLine(request,
                                                 String.valueOf(fault.statusCode()),
                                                 cause));
        }

        @Override
        public SliceVersionRegistry versionRegistry() {
            return inner.versionRegistry();
        }

        @Override
        public SliceRouter withObservability(String sliceName, VersioningMetricsSink sink) {
            return faultRouter(inner.withObservability(sliceName, sink), causes);
        }

        @Override
        public SliceRouter withInvocationCells(RouteDecorator decorator) {
            return faultRouter(inner.withInvocationCells(decorator), causes);
        }
    }
}
