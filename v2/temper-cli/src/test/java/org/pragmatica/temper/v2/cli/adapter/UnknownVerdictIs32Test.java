package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.FakeController.Reply;
import org.pragmatica.temper.v2.cli.wait.Parent;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.cli.wait.WaitSpec;
import org.pragmatica.temper.v2.cli.wait.Waiter;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;

/// G11 (S5:49-60): a verdict this CLI does not know, served by the controller, is 32 and never a pass, a failure or "not yet".
/// Read through the real client and the real wait: the wait ends on its first read, with a result whose code is 32, the unknown
/// verdict's subject named `protocol`, and that result written to the file like any other exit. A known verdict beside it
/// still reads (the unknown one does not poison the table).
class UnknownVerdictIs32Test {
    private static final Duration SHORT = Duration.ofMillis(300);

    @TempDir
    Path dir;

    private static String served(String verdict) {
        return "{\"id\":\"t10000000000\",\"state\":\"INGESTED\",\"lane\":\"main\",\"last_seq\":3,\"priority\":0,\"verdict\":\"" + verdict + "\"}";
    }

    private static WaitResult waited(FakeController controller, List<Duration> sleeps, String... ids) {
        var client = ControllerClient.controllerClient(controller.url(), "k", SHORT);

        return Waiter.run(WaitSpec.waitSpec(List.of(ids), Duration.ofMinutes(5), WaitSpec.DEFAULT_UNREACH),
                          InstantSource.system(),
                          duration -> record(sleeps, duration),
                          () -> Option.some(Parent.parent(1, Instant.EPOCH)),
                          client)
                     .unwrap();
    }

    private static Unit record(List<Duration> sleeps, Duration duration) {
        sleeps.add(duration);

        return Unit.unit();
    }

    @Test
    void unknownVerdict_isProtocol32_fromTheClient() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(served("BOGUS(x)")))) {
            var holder = new ReadFailure[1];

            ControllerClient.controllerClient(controller.url(), "k", SHORT).ticket("t10000000000").onFailure(cause -> holder[0] = (ReadFailure) cause);

            assertThat(holder[0]).isInstanceOf(ReadFailure.Protocol.class);
            assertThat(holder[0].code()).isEqualTo(32);
        }
    }

    @Test
    void unknownVerdict_endsTheWaitAt32_onTheFirstRead_withoutSleeping() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(served("BOGUS(x)"))).also("/api/v1/alarms", _ -> Reply.ok("[]"))) {
            var sleeps = new ArrayList<Duration>();
            var result = waited(controller, sleeps, "t10000000000");

            assertThat(result.code()).isEqualTo(32);
            assertThat(result.outcome().text()).isEqualTo("protocol");
            assertThat(result.subjects().get(0).outcome().text()).isEqualTo("protocol");
            assertThat(sleeps).isEmpty();
        }
    }

    @Test
    void unknownVerdict_isWrittenToTheResultFile_withCode32() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(served("PASSED(from-the-future)"))).also("/api/v1/alarms", _ -> Reply.ok("[]"))) {
            var target = dir.resolve("result.json");
            var result = waited(controller, new ArrayList<>(), "t10000000000");

            assertThat(ResultFile.write(target, result).isSuccess()).isTrue();
            var read = ProtocolJson.mapper().readString(Files.readString(target), WaitResult.class).unwrap();

            assertThat(read.code()).isEqualTo(32);
            assertThat(read).isEqualTo(result);
        }
    }
}
