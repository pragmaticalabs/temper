package org.pragmatica.temper.v2.cli.adapter;

import java.security.MessageDigest;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.adapter.FakeController.Reply;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;

/// WP2: the wire client against a local in-JVM controller (no host, no real controller). A ticket is read as the controller served
/// it (verdict, end of the record, hash of the record as the protocol's mapper writes it); a refused key is 31, an answer this CLI
/// cannot read is 32, a controller that is not reached (refused connection, hung, any other status) is UNREACH (21).
class ControllerClientTest {
    private static final UtcInstant ENDED = UtcInstant.fromWire("2026-12-03T10:00:00Z");

    private static TicketRecord record() {
        return TicketRecord.ticketRecord(TicketId.fromWire("t10000000000"), Option.none(), "h1", 1, "v1", ENDED, Option.some(ENDED),
                                         Option.some(ENDED), Option.some(ENDED), Option.some(1L << 30), Exit.Exited.exited(0),
                                         Option.some(0), false, WindowKills.NONE, WindowDeltas.quiet(), Counts.none(),
                                         ManifestResult.unspecified(), Summary.empty(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none())
                           .unwrap();
    }

    private static TicketRecord withMemory() {
        var base = record();

        return TicketRecord.ticketRecord(base.id(), base.spec(), base.host(), base.epoch(), base.agentVersion(), base.submittedAt(), base.startedAt(),
                                         base.endedAt(), base.ingestedAt(), base.diskFreeEnd(), base.exit(), base.rc(), base.cancelRequested(), base.window(),
                                         base.deltas(), base.counts(), base.manifest(), base.summary(), base.mutate(), base.archive(), base.findingsAbsent(),
                                         base.cause(), Option.some(3_000_000_000L), Option.some(1_200_000_000L), Option.none(), Option.none(), Option.none())
                           .unwrap();
    }

    private static String served(String verdictField, String recordField) {
        return "{\"id\":\"t10000000000\",\"state\":\"INGESTED\",\"lane\":\"main\",\"last_seq\":3,\"priority\":0" + verdictField + recordField + "}";
    }

    private static String recordJson() {
        return ProtocolJson.mapper().writeAsString(record()).unwrap();
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private static ControllerClient client(FakeController controller, String key) {
        return ControllerClient.controllerClient(controller.link(), key, FakeController.READ);
    }

    private static ControllerClient hungClient(FakeController controller, String key) {
        return ControllerClient.controllerClient(controller.link(), key, FakeController.HANG);
    }

    @Test
    void ticket_readsTheServedVerdict_theEndOfTheRecord_andTheHashOfTheRecord() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/",
                                                     _ -> Reply.ok(served(",\"verdict\":\"PASSED\"", ",\"record\":" + recordJson())))) {
            var reading = client(controller, "k").ticket("t10000000000").unwrap();

            assertThat(reading.verdict()).isEqualTo(Option.some(Verdict.Passed.passed()));
            assertThat(reading.endedAt()).isEqualTo(Option.some(ENDED));
            assertThat(reading.recordHash()).isEqualTo(Option.some(sha256(recordJson())));
        }
    }

    /// #470: a record stored before `mem_peak_bytes` and `mem_anon_end_bytes` has neither key and is still read; one that has them is read with them.
    @Test
    void ticket_aRecordStoredBeforeTheMemoryFigures_isStillRead() throws Exception {
        var stored = recordJson().replace(",\"mem_peak_bytes\":null,\"mem_anon_end_bytes\":null", "");

        assertThat(stored).doesNotContain("mem_peak_bytes");
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(served(",\"verdict\":\"PASSED\"", ",\"record\":" + stored)))) {
            var reading = client(controller, "k").ticket("t10000000000").unwrap();

            assertThat(reading.verdict()).isEqualTo(Option.some(Verdict.Passed.passed()));
            assertThat(reading.endedAt()).isEqualTo(Option.some(ENDED));
        }
    }

    @Test
    void ticket_aRecordWithTheMemoryFigures_isReadAndItsHashIsOfItsOwnJson() throws Exception {
        var measured = ProtocolJson.mapper().writeAsString(withMemory()).unwrap();

        assertThat(measured).contains("\"mem_peak_bytes\":3000000000,\"mem_anon_end_bytes\":1200000000");
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(served(",\"verdict\":\"PASSED\"", ",\"record\":" + measured)))) {
            var reading = client(controller, "k").ticket("t10000000000").unwrap();

            assertThat(reading.recordHash()).isEqualTo(Option.some(sha256(measured)));
        }
    }

    @Test
    void ticket_aColdFirstResponse_slowerThanTheHangBudget_isStillRead() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(served(",\"verdict\":\"PASSED\"", "")))
                                             .slowFirstResponse(FakeController.HANG.toMillis() + 100)) {
            var reading = client(controller, "k").ticket("t10000000000").unwrap();

            assertThat(reading.verdict()).isEqualTo(Option.some(Verdict.Passed.passed()));
        }
    }

    @Test
    void ticket_asksTheTicketPath_withTheKeyHeader() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(served("", "")))) {
            client(controller, "the-key").ticket("t90000000000");

            assertThat(controller.requests()).containsExactly("/api/v1/tickets/t90000000000|the-key");
        }
    }

    @Test
    void ticket_withNoVerdictAndNoRecord_readsAsNone() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(served("", "")))) {
            var reading = client(controller, "k").ticket("t10000000000").unwrap();

            assertThat(reading.verdict().isPresent()).isFalse();
            assertThat(reading.endedAt().isPresent()).isFalse();
            assertThat(reading.recordHash().isPresent()).isFalse();
        }
    }

    @Test
    void ticket_hostSilentRunning_isServedAsRunning_notAsATerminalVerdict() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/",
                                                     _ -> Reply.ok(served(",\"verdict\":\"RUNNING(host-silent: tunnel-down)\"", "")))) {
            var reading = client(controller, "k").ticket("t10000000000").unwrap();

            assertThat(reading.verdict()).isEqualTo(Option.some(Verdict.Running.running("tunnel-down")));
        }
    }

    @Test
    void refusedKey_is401_and_exits31() throws Exception {
        try (var controller = FakeController.serving("/api/v1/", _ -> new Reply(401, "{\"error\":\"no\"}"))) {
            var failure = failureOf(client(controller, "bad").ticket("t10000000000"));

            assertThat(failure).isInstanceOf(ReadFailure.Auth.class);
            assertThat(failure.code()).isEqualTo(31);
        }
    }

    @Test
    void unknownVerdictName_exits32() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(served(",\"verdict\":\"BOGUS(x)\"", "")))) {
            var failure = failureOf(client(controller, "k").ticket("t10000000000"));

            assertThat(failure).isInstanceOf(ReadFailure.Protocol.class);
            assertThat(failure.code()).isEqualTo(32);
        }
    }

    @Test
    void aBodyThatIsNotJson_exits32() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok("<html>proxy error</html>"))) {
            var failure = failureOf(client(controller, "k").ticket("t10000000000"));

            assertThat(failure).isInstanceOf(ReadFailure.Protocol.class);
            assertThat(failure.code()).isEqualTo(32);
        }
    }

    @Test
    void noConnection_isUnreach21() throws Exception {
        try (var nothing = UnlistenedPort.hold()) {
            var failure = failureOf(ControllerClient.controllerClient(FakeController.link("http://127.0.0.1:" + nothing.port()), "k", FakeController.HANG).ticket("t10000000000"));

            assertThat(failure).isInstanceOf(ReadFailure.Unreachable.class);
            assertThat(failure.code()).isEqualTo(21);
        }
    }

    @Test
    void aControllerThatHangs_isUnreach21_afterTheTimeout() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> {
            sleep(2_000);
            return Reply.ok(served("", ""));
        })) {
            var failure = failureOf(hungClient(controller, "k").ticket("t10000000000"));

            assertThat(failure).isInstanceOf(ReadFailure.Unreachable.class);
            assertThat(failure.code()).isEqualTo(21);
        }
    }

    @Test
    void aMissingRoute_is404_exits30_andNamesThePath() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> new Reply(404, "{}"))) {
            var failure = failureOf(client(controller, "k").ticket("t70000000000"));

            assertThat(failure).isInstanceOf(ReadFailure.Missing.class);
            assertThat(failure.code()).isEqualTo(30);
            assertThat(failure.message()).contains("/api/v1/tickets/t70000000000");
        }
    }

    @Test
    void aRedirect302_isNotFollowed_andExits32_namingTheStatus() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> new Reply(302, "{}"))) {
            var failure = failureOf(client(controller, "k").ticket("t10000000000"));

            assertThat(failure).isInstanceOf(ReadFailure.Protocol.class);
            assertThat(failure.code()).isEqualTo(32);
            assertThat(failure.message()).contains("302");
        }
    }

    @Test
    void aTeapot418_exits32_namingTheStatus() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> new Reply(418, "{}"))) {
            var failure = failureOf(client(controller, "k").ticket("t10000000000"));

            assertThat(failure).isInstanceOf(ReadFailure.Protocol.class);
            assertThat(failure.message()).contains("418");
        }
    }

    @Test
    void tooManyRequests429_isUnreach21() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> new Reply(429, "{}"))) {
            assertThat(failureOf(client(controller, "k").ticket("t10000000000"))).isInstanceOf(ReadFailure.Unreachable.class);
        }
    }

    @Test
    void aServerError_isUnreach21_notAVerdict() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> new Reply(503, "{}"))) {
            var failure = failureOf(client(controller, "k").ticket("t10000000000"));

            assertThat(failure).isInstanceOf(ReadFailure.Unreachable.class);
        }
    }

    @Test
    void queue_putsTheGivenPartsInTheQueryInOrder() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets", _ -> Reply.ok("[]"))) {
            var client = client(controller, "k");

            client.queue(Option.none(), Option.none(), Option.none()).unwrap();
            client.queue(Option.some("h1"), Option.some("SEALED"), Option.some("2026-12-01T00:00:00Z")).unwrap();
            client.queue(Option.none(), Option.some("RUNNING"), Option.none()).unwrap();

            assertThat(controller.queries()).containsExactly("null",
                                                             "host=h1&state=SEALED&since=2026-12-01T00%3A00%3A00Z",
                                                             "state=RUNNING");
        }
    }

    @Test
    void alarms_readTheServedIds() throws Exception {
        try (var controller = FakeController.serving("/api/v1/alarms",
                                                     _ -> Reply.ok("[{\"id\":\"host-stale(cloudbb-9)\",\"name\":\"host-stale\",\"subject\":\"cloudbb-9\"},"
                                                                   + "{\"id\":\"queue-stuck\",\"name\":\"queue-stuck\"}]"))) {
            var ids = client(controller, "k").alarms().unwrap();

            assertThat(ids).containsExactly("host-stale(cloudbb-9)", "queue-stuck");
        }
    }

    @Test
    void answered_carriesTheAlarmsBesideTheBody() throws Exception {
        try (var controller = FakeController.serving("/api/v1/alarms",
                                                     _ -> Reply.ok("[{\"id\":\"a-1\",\"name\":\"a\"}]"))) {
            var answered = client(controller, "k").answered(org.pragmatica.lang.Result.success("body")).unwrap();

            assertThat(answered.body()).isEqualTo("body");
            assertThat(answered.alarms()).isEqualTo(Option.some(java.util.List.of("a-1")));
        }
    }

    @Test
    void answered_whenTheAlarmsReadFails_stillAnswers_withAlarmsUnknown() throws Exception {
        try (var controller = FakeController.serving("/api/v1/alarms", _ -> new Reply(500, "{}"))) {
            var answered = client(controller, "k").answered(org.pragmatica.lang.Result.success("body")).unwrap();

            assertThat(answered.body()).isEqualTo("body");
            assertThat(answered.alarms().isPresent()).isFalse();
        }
    }

    @Test
    void answered_aFailedBody_staysAFailure_andReadsNoAlarms() throws Exception {
        try (var controller = FakeController.serving("/api/v1/alarms", _ -> Reply.ok("[]"))) {
            var answered = client(controller, "k").answered(ReadFailure.Auth.auth(401, "401").<String>result());

            assertThat(answered.isFailure()).isTrue();
            assertThat(controller.requests()).isEmpty();
        }
    }

    private static ReadFailure failureOf(org.pragmatica.lang.Result<?> result) {
        var holder = new ReadFailure[1];

        result.onFailure(cause -> holder[0] = (ReadFailure) cause);

        assertThat(holder[0]).as("the read failed with a ReadFailure").isNotNull();

        return holder[0];
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
