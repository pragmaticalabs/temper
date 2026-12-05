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
import org.pragmatica.temper.v2.controller.Alarm;


/// The one place temperd writes its journal lines (CTO C-V210-ACCEPT, the pre-rehearsal log gate): every `5xx` a route answers and every
/// alarm it serves is written to stderr, which is the unit's journal under systemd, whatever the logging configuration of the process
/// says. The frozen Terra router already logs a `5xx` at WARN through SLF4J; that line lives and dies with the third-party logger's name,
/// level and config, and carries no temperd tag, so this one is written next to it, not instead of it (MARKED GUESS: in production both
/// appear; settle by `journalctl -u temperd` after one forced fault).
///
/// - [#router]: the only way a temperd route factory builds its router. The router it returns answers exactly as the frozen one does and
///   writes `temperd 5xx: <METHOD> <path> status=<code> requestId=<id> cause=<message>` for every answer of `500` or above, the cause
///   being the one the route's handler failed with (a null success or a serialization failure has no handler cause: the line says so).
/// - [#alarms]: the only way an alarm list is served; writes `temperd alarm open: <alarm>` for each open alarm of the list it passes on.
///   Alarms are computed on each read (§9), so a line is written per read of an open alarm (MARKED GUESS: a poller reading every few
///   seconds repeats it; settle by the rehearsal's real poll rate before adding a first-seen set).
///
/// The architecture rule `FaultGate` keeps every route factory and alarm list on this class.
public interface FaultLog {
    String FAULT_MARK = "temperd 5xx: ";
    String ALARM_MARK = "temperd alarm open: ";

    String NO_HANDLER_CAUSE = "none from the route handler (a null success or a response serialization failure): see the SliceRouter WARN line with this requestId";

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

    private static String faultLine(HttpRequestContext request, HttpResponseData response, Option<Cause> cause) {
        return FAULT_MARK + request.method()
             + " " + request.path()
             + " status=" + response.statusCode()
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

    @Contract
    private static void write(String line) {
        System.err.println(line);
    }

    record faultRouter(SliceRouter inner, Map<String, Cause> causes) implements SliceRouter {
        static faultRouter faultRouter(SliceRouter inner, Map<String, Cause> causes) {
            return new faultRouter(inner, causes);
        }

        @Override
        public Promise<HttpResponseData> handle(HttpRequestContext request) {
            return inner.handle(request)
                        .withSuccess(response -> answered(request, response));
        }

        /// Takes the handler's cause of this request out of the map whatever the status, so a refused request leaves nothing behind.
        @Contract
        private void answered(HttpRequestContext request, HttpResponseData response) {
            var cause = Option.option(causes.remove(request.requestId()));

            Option.some(response)
                  .filter(FaultLog::isServerFault)
                  .onPresent(fault -> write(faultLine(request, fault, cause)));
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
