package org.pragmatica.temper.v2.cli.adapter;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.FakeController.Reply;
import org.pragmatica.temper.v2.cli.wait.Parent;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.cli.wait.WaitSpec;
import org.pragmatica.temper.v2.cli.wait.Waiter;

import static org.assertj.core.api.Assertions.assertThat;

/// F4 (report v214): a 200 whose body is `{}` is not a ticket the controller shows no verdict for yet (that one carries its
/// `id` and state): it is an answer this CLI cannot read, 32, at once. Read through the real client and the real wait, the
/// pin is that the wait ends on its first read, long before its deadline, and sleeps never.
class EmptyTicketBodyIs32Test {
    private static final Duration SHORT = Duration.ofMillis(300);

    private static Cause failureOf(Result<?> result) {
        var holder = new Cause[1];

        result.onFailure(cause -> holder[0] = cause);
        assertThat(holder[0]).as("the read failed: %s", result).isNotNull();

        return holder[0];
    }

    @Test
    void emptyObject_isProtocol32_fromTheClient() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok("{}"))) {
            var failure = failureOf(ControllerClient.controllerClient(controller.url(), "k", SHORT).ticket("t10000000000"));

            assertThat(failure).isInstanceOf(ReadFailure.Protocol.class);
            assertThat(((ReadFailure) failure).code()).isEqualTo(32);
        }
    }

    @Test
    void bodyWithNoIdAtAll_isProtocol32_fromTheClient() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok("{\"state\":\"INGESTED\",\"lane\":\"main\"}"))) {
            var failure = failureOf(ControllerClient.controllerClient(controller.url(), "k", SHORT).ticket("t10000000000"));

            assertThat(failure).isInstanceOf(ReadFailure.Protocol.class);
        }
    }

    @Test
    void theWait_endsAt32_onTheFirstRead_notAtTheDeadline() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok("{}")).also("/api/v1/alarms", _ -> Reply.ok("[]"))) {
            var client = ControllerClient.controllerClient(controller.url(), "k", SHORT);
            var sleeps = new ArrayList<Duration>();
            var started = Instant.now();
            var result = Waiter.run(WaitSpec.waitSpec(List.of("t10000000000"), Duration.ofSeconds(2), WaitSpec.DEFAULT_UNREACH),
                                    InstantSource.system(),
                                    duration -> sleep(sleeps, duration),
                                    () -> Option.some(Parent.parent(1, Instant.EPOCH)),
                                    client).unwrap();

            assertThat(result.code()).isEqualTo(32);
            assertThat(result.outcome().text()).isEqualTo("protocol");
            assertThat(sleeps).isEmpty();
            assertThat(Duration.between(started, Instant.now())).isLessThan(Duration.ofSeconds(2));
        }
    }

    private static Unit sleep(List<Duration> sleeps, Duration duration) {
        sleeps.add(duration);
        try {
            Thread.sleep(50);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }

        return Unit.unit();
    }
}
