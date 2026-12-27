package org.pragmatica.temper.v2.cli.adapter;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.adapter.FakeController.Reply;

import static org.assertj.core.api.Assertions.assertThat;

/// O-1224: what `temper admin overbook` puts on the wire, and that the controller's reason for a refusal reaches the operator.
class OverbookRouteTest {
    private final AtomicReference<Reply> reply = new AtomicReference<>(Reply.ok("{\"outcome\":\"ok\"}"));
    private FakeController controller;
    private ControllerClient client;

    @BeforeEach
    void start() throws Exception {
        controller = FakeController.serving("/", _ -> reply.get());
        client = ControllerClient.controllerClient(controller.link(), "k-admin", FakeController.READ);
    }

    @AfterEach
    void stop() {
        controller.close();
    }

    @Test
    void aPair_andOff_goToTheHostsRoute_eachValueUnderItsName() {
        assertThat(client.overbook("host-a", "150", Option.some("6"), "ours").unwrap()).isEqualTo("{\"outcome\":\"ok\"}");
        assertThat(client.overbook("host-a", "off", Option.none(), "product").isSuccess()).isTrue();

        assertThat(controller.requests()).containsExactly("/api/v1/hosts/host-a/overbook|k-admin", "/api/v1/hosts/host-a/overbook|k-admin");
        assertThat(controller.queries()).containsExactly("percent=150&jobs=6&cause=ours", "percent=off&cause=product");
    }

    @Test
    void aValueWithAnAmpersand_staysOneValue() {
        client.overbook("a/b", "1&percent=off", Option.some("6&x"), "ours");

        assertThat(controller.queries()).containsExactly("percent=1%26percent%3Doff&jobs=6%26x&cause=ours");
    }

    @ParameterizedTest
    @CsvSource({"400,Overbook 200 percent with 6 jobs: only 100 to 175 percent", "404,No host nobody",
                "409,Host host-a has 11811160064 bytes for jobs: below 20 GiB"})
    void theReasonOfARefusal_reachesTheOperator(int status, String reason) {
        reply.set(new Reply(status, "{\"title\":\"t\",\"status\":" + status + ",\"detail\":\"" + reason + "\"}"));

        var refused = client.overbook("host-a", "150", Option.some("6"), "ours").fold(cause -> cause, _ -> (Cause) null);

        assertThat(refused).isInstanceOf(Refusal.class);
        assertThat(((Refusal) refused).code()).isEqualTo(30);
        assertThat(refused.message()).contains(reason);
    }
}
