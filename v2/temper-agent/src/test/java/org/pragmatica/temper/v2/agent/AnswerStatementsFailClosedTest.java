package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.entry.PollReply;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.DesiredAgent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.EntryFixtures.ID;
import static org.pragmatica.temper.v2.agent.ProductionWiringFixture.stating;

/// WP9 F1 (C-WP9-UNWIRED): the answer's statements the agent does not carry out yet (`acks[]`, `H_ctl_override`, `desired_agent`,
/// `alarms`) are stand-ins that fail closed: they succeed when the answer states nothing, and fail naming the statement when it
/// states one. Never yes: an answer that the agent would drop quietly fails the poll, and the controller states it again.
class AnswerStatementsFailClosedTest {
    private String failure(Path dir, PollReply reply) {
        var polled = new ProductionWiringFixture(dir).loopReplying(reply).pollOnce();
        var message = new StringBuilder();

        polled.onSuccess(done -> {}).onFailure(cause -> message.append(cause.message()));
        return message.toString();
    }

    @Test
    void anAnswerThatStatesNothing_succeeds(@TempDir Path dir) {
        var reply = stating(List.of(), List.of(), Option.none(), Option.none(), List.of());

        assertThat(new ProductionWiringFixture(dir).loopReplying(reply).pollOnce().isSuccess()).isTrue();
    }

    @Test
    void acks_areCarriedOut_anAckForATicketThisHostDidNotUploadIsIgnoredAndThePollSucceeds(@TempDir Path dir) {
        var reply = stating(List.of(), List.of(ID), Option.none(), Option.none(), List.of());

        assertThat(new ProductionWiringFixture(dir).loopReplying(reply).pollOnce().isSuccess()).isTrue();
    }

    @Test
    void hCtlOverride_failsPending(@TempDir Path dir) {
        assertThat(failure(dir, stating(List.of(), List.of(), Option.some(0L), Option.none(), List.of()))).contains("pending", "H_ctl_override");
    }

    @Test
    void desiredAgent_failsPending(@TempDir Path dir) {
        var desired = Option.some(DesiredAgent.desiredAgent("abc", "def"));

        assertThat(failure(dir, stating(List.of(), List.of(), Option.none(), desired, List.of()))).contains("pending", "desired_agent");
    }

    @Test
    void alarms_failPending(@TempDir Path dir) {
        assertThat(failure(dir, stating(List.of(), List.of(), Option.none(), Option.none(), List.of("disk")))).contains("pending", "alarms");
    }
}
