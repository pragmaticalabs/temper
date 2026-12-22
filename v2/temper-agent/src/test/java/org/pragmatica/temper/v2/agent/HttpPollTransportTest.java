package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.EntryFixtures.Calls;
import org.pragmatica.temper.v2.agent.EntryFixtures.Halted;
import org.pragmatica.temper.v2.agent.adapter.HttpPollTransport;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.FaultPoint;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.agent.entry.PollTransport;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.temper.v2.agent.EntryFixtures.ID;
import static org.pragmatica.temper.v2.agent.EntryFixtures.KEY_VALUE;
import static org.pragmatica.temper.v2.agent.EntryFixtures.answer;
import static org.pragmatica.temper.v2.agent.EntryFixtures.poll;

/// The poll client against a fake controller (a local HTTP stub serving scripted answers, S2's own words): the request is the
/// protocol's `POST /agent/v1/poll` with the agent key and the poll body, the answer decodes to the protocol's answer, a retired
/// epoch (410) is its own reply, and every other outcome is a failure whose text never carries the key.
class HttpPollTransportTest {
    private HttpServer server;
    // Written by the server's handler thread, read by the test thread: copy-on-write lists publish every add safely (flake rule).
    private final List<String> methods = new CopyOnWriteArrayList<>();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<String> keys = new CopyOnWriteArrayList<>();
    private final List<String> contentTypes = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private volatile String reply = "";

    @BeforeEach
    void startFakeController() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            methods.add(exchange.getRequestMethod());
            paths.add(exchange.getRequestURI().getPath());
            keys.add(String.valueOf(exchange.getRequestHeaders().getFirst("X-API-Key")));
            contentTypes.add(String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")));
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var bytes = reply.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopFakeController() {
        server.stop(0);
    }

    private URI controller() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private PollTransport transport(FaultHook hooks) {
        return HttpPollTransport.httpPollTransport(HttpClient.newHttpClient(), controller(), AgentKey.agentKey(KEY_VALUE).unwrap(), hooks);
    }

    private static String answerJson() {
        return ProtocolJson.mapper().writeAsString(answer(some(5L), List.of(), List.of(ID), List.of())).unwrap();
    }

    @Test
    void poll_isPostedToTheProtocolRoute_withTheKeyAndTheBody() {
        reply = answerJson();

        transport(FaultHook.none()).exchange(poll(5)).unwrap();

        assertThat(methods).containsExactly("POST");
        assertThat(paths).containsExactly("/agent/v1/poll");
        assertThat(keys).containsExactly(KEY_VALUE);
        assertThat(contentTypes.getFirst()).startsWith("application/json");
        assertThat(ProtocolJson.mapper().readString(bodies.getFirst(), PollBody.class).unwrap()).isEqualTo(poll(5));
    }

    @Test
    void answer_isDecodedToTheProtocolAnswer() {
        reply = answerJson();

        var result = transport(FaultHook.none()).exchange(poll(5)).unwrap();

        assertThat(result).isInstanceOfSatisfying(PollReply.Answered.class, answered -> {
            assertThat(answered.body().epoch()).isEqualTo(some(5L));
            assertThat(answered.body().running()).containsExactly(ID);
        });
    }

    @Test
    void status410_isTheRetiredReply() {
        status.set(410);

        assertThat(transport(FaultHook.none()).exchange(poll(5)).unwrap()).isInstanceOf(PollReply.Retired.class);
    }

    @Test
    void otherStatuses_areFailures_namingTheStatus() {
        status.set(503);

        var failure = transport(FaultHook.none()).exchange(poll(5));

        assertThat(failure.isFailure()).isTrue();
        failure.onSuccess(reply -> org.junit.jupiter.api.Assertions.fail()).onFailure(cause -> assertThat(cause.message()).contains("503"));
    }

    @Test
    void status401_isTheRejectedKey_notAGenericRefusal() {
        status.set(401);
        reply = "echo " + KEY_VALUE;

        var failure = transport(FaultHook.none()).exchange(poll(5));

        failure.onSuccess(value -> org.junit.jupiter.api.Assertions.fail())
               .onFailure(cause -> assertThat(cause).isInstanceOf(AgentError.KeyRejected.class));
        failure.onFailure(cause -> assertThat(cause.message()).contains("401").contains("key").doesNotContain(KEY_VALUE));
    }

    @Test
    void status403_staysAGenericRefusal() {
        status.set(403);

        transport(FaultHook.none()).exchange(poll(5))
                                   .onSuccess(value -> org.junit.jupiter.api.Assertions.fail())
                                   .onFailure(cause -> assertThat(cause).isInstanceOf(AgentError.Refused.class));
    }

    @Test
    void unreadableAnswer_isAFailure() {
        reply = "{\"answer_seq\": \"nine\"}";

        assertThat(transport(FaultHook.none()).exchange(poll(5)).isFailure()).isTrue();
    }

    /// #550, why the controller offers a new kind only to an agent that named it: this is what an agent does with ONE offer of a kind it does not know. The answer is decoded at once, so the whole poll is
    /// lost with it: the offer it could run beside it, `running` and `revoked` too.
    @Test
    void oneOfferOfAnUnknownKind_losesTheWholeAnswer() {
        var known = ProtocolJson.mapper()
                                .writeAsString(answer(some(5L), List.of(EntryFixtures.offer(ID, 1), EntryFixtures.offer(TicketId.fromWire("t00000000002"), 2)), List.of(ID), List.of()))
                                .unwrap();

        reply = known;
        assertThat(transport(FaultHook.none()).exchange(poll(5)).unwrap()).as("the same answer with kinds it knows").isInstanceOf(PollReply.Answered.class);

        reply = known.replaceFirst("\"kind\":\"build\"", "\"kind\":\"later\"");
        assertThat(reply).as("one offer of the two is of an unknown kind").contains("\"kind\":\"later\"").contains("\"kind\":\"build\"");
        transport(FaultHook.none()).exchange(poll(5))
                                   .onSuccess(value -> org.junit.jupiter.api.Assertions.fail())
                                   .onFailure(cause -> assertThat(cause).isInstanceOf(AgentError.BadAnswer.class));
    }

    @Test
    void unreachableController_isAFailure_notAThrow_andTheKeyIsNotInIt() throws Exception {
        try (var nothing = UnlistenedPort.hold()) {
            var dead = HttpPollTransport.httpPollTransport(HttpClient.newHttpClient(), URI.create("http://127.0.0.1:" + nothing.port()),
                                                           AgentKey.agentKey(KEY_VALUE).unwrap(), FaultHook.none());

            var failure = dead.exchange(poll(5));

            assertThat(failure.isFailure()).isTrue();
            failure.onSuccess(reply -> org.junit.jupiter.api.Assertions.fail()).onFailure(cause -> assertThat(cause.message()).doesNotContain(KEY_VALUE));
        }
    }

    @Test
    void failureTexts_neverCarryTheKey() {
        status.set(500);
        reply = "echo " + KEY_VALUE;

        var failure = transport(FaultHook.none()).exchange(poll(5));

        failure.onSuccess(value -> org.junit.jupiter.api.Assertions.fail()).onFailure(cause -> assertThat(cause.message()).doesNotContain(KEY_VALUE));
    }

    @Test
    void pollAnsweredPoint_firesAfterTheControllerAnswered_beforeTheAnswerIsRead() {
        reply = answerJson();
        var calls = new Calls();
        var halting = EntryFixtures.haltingAt(calls, FaultPoint.POLL_ANSWERED);

        assertThatThrownBy(() -> transport(halting).exchange(poll(5))).isInstanceOfSatisfying(Halted.class,
                                                                                              halted -> assertThat(halted.point).isEqualTo(FaultPoint.POLL_ANSWERED));
        assertThat(methods).hasSize(1);
        assertThat(calls.list).containsExactly("hook:ib1-step2-poll-answered");
    }

    @Test
    void noFaultSelected_theTransportNeverHalts() {
        reply = answerJson();

        assertThat(transport(EntryFixtures.recordingOnly(new Calls())).exchange(poll(5)).isSuccess()).isTrue();
    }

    @Test
    void emptyAnswerWithoutEpoch_isAnAnswerToo() {
        reply = ProtocolJson.mapper().writeAsString(answer(none(), List.of(), List.of(), List.of())).unwrap();

        assertThat(transport(FaultHook.none()).exchange(poll(5)).unwrap()).isInstanceOf(PollReply.Answered.class);
    }
}
