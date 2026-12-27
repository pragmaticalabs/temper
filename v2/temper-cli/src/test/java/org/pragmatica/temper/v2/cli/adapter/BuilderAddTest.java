package org.pragmatica.temper.v2.cli.adapter;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.cli.Env;
import org.pragmatica.temper.v2.cli.adapter.FakeController.Reply;
import org.pragmatica.temper.v2.protocol.link.ControllerLink;

import static org.assertj.core.api.Assertions.assertThat;

/// `builder add <name>` over HTTP: it prints the command for the new server with the controller's address, its certificate and the code the controller gave.
class BuilderAddTest {
    private static final String PIN = "5e".repeat(32);
    private static final ControllerLink PUBLIC = ControllerLink.controllerLink("https://203.0.113.7:8443", Option.some(PIN)).unwrap();

    private final AtomicReference<Reply> reply = new AtomicReference<>(new Reply(200, "{\"verb\":\"enrol-code\",\"outcome\":\"builder-1.c0de\"}"));
    private FakeController controller;

    @BeforeEach
    void start() throws Exception {
        controller = FakeController.serving("/", _ -> reply.get());
    }

    @AfterEach
    void stop() {
        controller.close();
    }

    @Test
    void theCommandCarriesTheAddressTheCertificateAndTheCode() {
        var answer = add(PUBLIC, "builder-1");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.out()).startsWith("curl -fsSLo setup-builder https://")
                                .endsWith("/setup-builder && sudo python3 setup-builder https://203.0.113.7:8443 " + PIN + " builder-1.c0de\n");
        assertThat(controller.requests()).containsExactly("/api/v1/hosts/builder-1/enrol-code|k-admin");
        assertThat(controller.queries()).containsExactly("cause=ours");
    }

    @Test
    void anAddressOnlyThisMachineReaches_isRefused_beforeACodeIsMade() {
        var answer = add(controller.link(), "builder-1");

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("a builder needs the https address");
        assertThat(controller.requests()).isEmpty();
    }

    /// A pinned https address can be a tunnel's end on this machine: the pin alone does not make it one a new server reaches.
    @Test
    void aPinnedAddressOnlyThisMachineReaches_isRefused_beforeACodeIsMade() {
        for (var url : List.of("https://127.0.0.1:18443", "https://LocalHost:18443", "https://[::1]:18443")) {
            var answer = add(ControllerLink.controllerLink(url, Option.some(PIN)).unwrap(), "builder-1");

            assertThat(answer.code()).as(url).isEqualTo(30);
            assertThat(answer.err()).as(url).contains("a builder needs the https address");
        }

        assertThat(controller.requests()).isEmpty();
    }

    /// What `builder open` asks for after a pass.
    @Test
    void openingAsksTheControllerToUndrainThatBuilder() {
        reply.set(new Reply(200, "{\"verb\":\"undrain\",\"outcome\":\"ACTIVE\"}"));

        var client = ControllerClient.controllerClient(controller.link(), "k-admin", FakeController.READ);
        var opened = ControllerBuilders.controllerBuilders(PUBLIC, client).undrain("builder-1", "ours");

        assertThat(opened).isEqualTo(Result.success("ACTIVE"));
        assertThat(controller.requests()).containsExactly("/api/v1/hosts/builder-1/undrain|k-admin");
        assertThat(controller.queries()).containsExactly("cause=ours");
    }

    @Test
    void aNameThatHasABuilder_isRefusedInTheControllersWords() {
        reply.set(new Reply(409, "{\"detail\":\"builder-1 cannot enrol-code\"}"));

        var answer = add(PUBLIC, "builder-1");

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.out()).isEmpty();
        assertThat(answer.err()).contains("builder-1 cannot enrol-code");
    }

    @Test
    void aForgottenOrASurplusWord_isUsage() {
        assertThat(run(PUBLIC, "builder").code()).isEqualTo(30);
        assertThat(run(PUBLIC, "builder", "add").code()).isEqualTo(30);
        assertThat(run(PUBLIC, "builder", "add", "a", "b").code()).isEqualTo(30);
        assertThat(controller.requests()).isEmpty();
    }

    private Cli.Answer add(ControllerLink told, String name) {
        return run(told, "builder", "add", name);
    }

    private Cli.Answer run(ControllerLink told, String... words) {
        var client = ControllerClient.controllerClient(controller.link(), "k-admin", FakeController.READ);
        var env = Env.env(client, client, null, null, null, null, null, null).withBuilders(ControllerBuilders.controllerBuilders(told, client));

        return Cli.run(List.of(words), Result.success(env));
    }
}
