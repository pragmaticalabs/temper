package org.pragmatica.temper.v2.temperd.fault;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.aether.http.adapter.ErrorMapper;
import org.pragmatica.aether.http.adapter.RouteDecorator;
import org.pragmatica.aether.http.adapter.SliceRouter;
import org.pragmatica.aether.http.handler.HttpRequestContext;
import org.pragmatica.aether.http.handler.HttpResponseData;
import org.pragmatica.http.routing.Route;
import org.pragmatica.http.routing.RouteMountMode;
import org.pragmatica.http.routing.RouteSource;
import org.pragmatica.http.routing.SliceVersionRegistry;
import org.pragmatica.http.routing.VersioningMetricsSink;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.controller.Alarm;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.temperd.Stderr;

import static org.assertj.core.api.Assertions.assertThat;

/// Invariant (CTO C-V228-R1): `FaultLog` is the one place a journal line is rendered, and the line is ONE line whatever the request or
/// an agent put into it: every control character of the whole line (C0, DEL, C1 with U+0085, U+2028, U+2029) leaves as a visible
/// escape. A handler that throws synchronously is lifted (a line and a `500`), and the cause map holds nothing for a request that is
/// done on any path. Breaking inputs: a decoded path carrying `%0A`, an agent's `local_alarms[]` entry carrying `\n\r`, a handler
/// `throw`, an inner promise that fails after the handler's failure was noted.
class FaultLogLineTest {
    private static final String FORGED = "temperd alarm open: forged";

    static Stream<Arguments> controls() {
        return Stream.of(Arguments.of("\n", "\\n"),
                         Arguments.of("\r", "\\r"),
                         Arguments.of("\t", "\\t"),
                         Arguments.of("\u0000", "\\u0000"),
                         Arguments.of("\u001b", "\\u001B"),
                         Arguments.of("\u007f", "\\u007F"),
                         Arguments.of("\u0085", "\\u0085"),
                         Arguments.of(" ", "\\u2028"),
                         Arguments.of(" ", "\\u2029"));
    }

    @ParameterizedTest
    @MethodSource("controls")
    void aControlCharacterInTheDecodedPath_leavesAsAnEscape_inOneLine(String control, String escape) throws Exception {
        var router = FaultLog.faultRouter.faultRouter(answering(500), new ConcurrentHashMap<>());

        var lines = Stderr.during(() -> router.handle(request("/api/v1/tickets/x" + control + FORGED, "req-1")).await());

        assertThat(lines).as("one journal line").hasSize(1);
        assertThat(lines.getFirst()).startsWith("temperd 5xx: GET /api/v1/tickets/x" + escape + FORGED + " status=500");
    }

    @Test
    void aDecodedPathWithAnEncodedNewline_isOneEscapedLine() throws Exception {
        var router = FaultLog.faultRouter.faultRouter(answering(503), new ConcurrentHashMap<>());

        var lines = Stderr.during(() -> router.handle(request("/api/v1/tickets/x\n" + FORGED, "req-1")).await());

        assertThat(lines).as("one journal line").hasSize(1);
        assertThat(lines.getFirst()).contains("x\\n" + FORGED).contains("status=503");
    }

    @Test
    void aControlCharacterInTheCause_leavesAsAnEscape_inOneLine() throws Exception {
        var causes = new ConcurrentHashMap<String, Cause>();
        var router = FaultLog.faultRouter.faultRouter(answering(500), causes);

        causes.put("req-1", Causes.cause("store \u001b[31mdown " + FORGED));
        var lines = Stderr.during(() -> router.handle(request("/x", "req-1")).await());

        assertThat(lines).as("one journal line").hasSize(1);
        assertThat(lines.getFirst()).contains("store \\u001B[31mdown\\u2028" + FORGED);
    }

    @ParameterizedTest
    @MethodSource("controls")
    void aControlCharacterInAnAlarmName_leavesAsAnEscape_inOneLine(String control, String escape) throws Exception {
        var open = List.of(Alarm.about("evil" + control + FORGED, "host-a"));

        var lines = Stderr.during(() -> FaultLog.alarms(open));

        assertThat(lines).as("one journal line").hasSize(1);
        assertThat(lines.getFirst()).isEqualTo("temperd alarm open: evil" + escape + FORGED + "(host-a)");
    }

    @Test
    void aHandlerThatThrowsSynchronously_isLifted_aLineAnd500() throws Exception {
        var router = FaultLog.router(RouteSource.routeSource(Route.<String> get("/boom")
                                                                  .to(_ -> {
                                                                      throw new IllegalStateException("handler broke");
                                                                  })
                                                                  .asJson()),
                                     ErrorMapper.defaultMapper(),
                                     ProtocolJson.mapper(),
                                     RouteMountMode.pathMode());
        var answers = new ArrayList<HttpResponseData>();
        var escaped = new ArrayList<Throwable>();

        var lines = Stderr.during(() -> answerOrNote(router, answers, escaped));

        assertThat(escaped).as("the exception does not escape to the server").isEmpty();
        assertThat(answers).as("the request is answered").hasSize(1);
        assertThat(answers.getFirst().statusCode()).isEqualTo(500);
        assertThat(lines).as("one journal line").hasSize(1);
        assertThat(lines.getFirst()).contains("temperd 5xx: GET /boom status=500")
                                    .contains("requestId=req-9")
                                    .contains("handler broke");
    }

    @Test
    void anInnerPromiseThatFailsAfterTheHandlerFailed_leavesTheCauseMapEmpty() throws Exception {
        var causes = new ConcurrentHashMap<String, Cause>();
        Function<HttpRequestContext, Promise<HttpResponseData>> failsAfterNoting = request -> {
            causes.put(request.requestId(), Causes.cause("handler failed"));
            return Causes.cause("inner failed").promise();
        };
        var router = FaultLog.faultRouter.faultRouter(new Stub(failsAfterNoting), causes);

        Stderr.during(() -> router.handle(request("/x", "req-1")).await());

        assertThat(causes).as("no entry left for a done request").isEmpty();
    }

    @Test
    void aSuccessfulPromiseCarryingAFailureResult_labelsTheMissingCauseHonestly() throws Exception {
        var router = FaultLog.router(RouteSource.routeSource(Route.<Object> get("/odd")
                                                                  .to(_ -> Promise.success((Object) Causes.cause("inside a success").<Object> result()))
                                                                  .asJson()),
                                     ErrorMapper.defaultMapper(),
                                     ProtocolJson.mapper(),
                                     RouteMountMode.pathMode());

        var lines = Stderr.during(() -> router.handle(request("/odd", "req-2")).await());

        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).contains("status=500").contains("failure Result carried by a successful promise");
    }

    private static Object answerOrNote(SliceRouter router, List<HttpResponseData> answers, List<Throwable> escaped) {
        try {
            return answers.add(router.handle(request("/boom", "req-9")).await().unwrap());
        } catch (RuntimeException thrown) {
            return escaped.add(thrown);
        }
    }

    private static Stub answering(int status) {
        return new Stub(_ -> Promise.success(HttpResponseData.httpResponseData(status, "x")));
    }

    private static HttpRequestContext request(String path, String requestId) {
        return HttpRequestContext.httpRequestContext(path, "GET", Map.of(), Map.of(), requestId);
    }

    private record Stub(Function<HttpRequestContext, Promise<HttpResponseData>> answer) implements SliceRouter {
        @Override
        public Promise<HttpResponseData> handle(HttpRequestContext request) {
            return answer.apply(request);
        }

        @Override
        public SliceVersionRegistry versionRegistry() {
            throw new UnsupportedOperationException();
        }

        @Override
        public SliceRouter withObservability(String sliceName, VersioningMetricsSink sink) {
            return this;
        }

        @Override
        public SliceRouter withInvocationCells(RouteDecorator decorator) {
            return this;
        }
    }
}
