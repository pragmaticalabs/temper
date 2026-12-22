package org.pragmatica.temper.v2.cli.adapter;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.cli.adapter.FakeController.Reply;

import static org.assertj.core.api.Assertions.assertThat;

/// #538, C-T538: a ticket the controller answered with its re-book's seal reads as one result: the wait names the re-book, `show --brief` names the original.
class RebookedAnswerTest {
    private static final String BODY = "{\"id\":\"t20000000000\",\"state\":\"SEALED\",\"original\":\"t10000000000\",\"rebooked_as\":\"t20000000000\"}";

    @Test
    void theClient_readsTheRebooksIdAsTheOneThatAnswered() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok(BODY))) {
            var reading = ControllerClient.controllerClient(controller.url(), "k", FakeController.READ).ticket("t10000000000").unwrap();

            assertThat(reading.rebookedAs().or("")).isEqualTo("t20000000000");
        }
    }

    @Test
    void aTicketThatWasNotRebooked_readsNoRebook() throws Exception {
        try (var controller = FakeController.serving("/api/v1/tickets/", _ -> Reply.ok("{\"id\":\"t10000000000\",\"state\":\"WAITING\"}"))) {
            var reading = ControllerClient.controllerClient(controller.url(), "k", FakeController.READ).ticket("t10000000000").unwrap();

            assertThat(reading.rebookedAs().isPresent()).isFalse();
        }
    }

    @Test
    void briefPrintsTheOriginalId() {
        assertThat(BriefLine.brief(BODY).unwrap()).startsWith("t20000000000 (re-book of t10000000000) SEALED");
    }
}
