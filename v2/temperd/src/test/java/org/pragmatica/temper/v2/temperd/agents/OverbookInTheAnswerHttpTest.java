package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.temperd.LockWaits;

import static org.assertj.core.api.Assertions.assertThat;

/// O-1224: every answer states the percent the host's row holds at that poll; a host without a pair gets the answer it always got.
class OverbookInTheAnswerHttpTest extends AgentsTestBase {
    private static final String HOST = "host-a";
    private static final String PAIR = "SELECT coalesce(overbook_percent::text, 'none') || '/' || coalesce(overbook_jobs::text, 'none') FROM hosts WHERE name = '"
                                     + HOST + "'";
    private static final String ON = "UPDATE hosts SET overbook_percent = 150, overbook_jobs = 6 WHERE name = '" + HOST + "'";

    @BeforeEach
    void anActiveHost() throws Exception {
        insertHost(HOST, "ACTIVE", 1);
    }

    private Option<Integer> percentOfAPoll() throws Exception {
        var response = post(HOST, poll(1, List.of()));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return answer(response).overbookPercent();
    }

    @Test
    void withoutAPair_theAnswerHasNoSuchKey() throws Exception {
        assertThat(query(PAIR)).isEqualTo("none/none");
        assertThat(post(HOST, poll(1, List.of())).body()).contains("\"answer_seq\"").doesNotContain("overbook");
    }

    @Test
    void thePercent_isStatedInEveryAnswer_andFollowsTheRowFromPollToPoll() throws Exception {
        sql(ON);
        assertThat(percentOfAPoll()).isEqualTo(Option.some(150));
        assertThat(percentOfAPoll()).as("stated again").isEqualTo(Option.some(150));

        sql("UPDATE hosts SET overbook_percent = 125");
        assertThat(percentOfAPoll()).as("changed between two polls").isEqualTo(Option.some(125));

        sql("UPDATE hosts SET overbook_percent = NULL, overbook_jobs = NULL");
        assertThat(percentOfAPoll()).as("off").isEqualTo(Option.none());
        assertThat(query(PAIR)).isEqualTo("none/none");
    }

    @Test
    void aPollThatWaitsWhileThePairIsSet_statesIt_andDoesNotWriteItAway() throws Exception {
        try (var held = holdHosts()) {
            var pending = postLater(HOST, poll(1, List.of()));

            LockWaits.awaitBlockedBy(jdbcUrl(), LockWaits.backendOf(held.connection()));
            try (var handle = held.connection().createStatement()) {
                handle.execute(ON);
            }
            held.release();

            assertThat(answer(pending.join()).overbookPercent()).isEqualTo(Option.some(150));
        }
        assertThat(query(PAIR)).isEqualTo("150/6");
    }

    @Test
    void aPollThatWaitsWhileThePairIsCleared_leavesItCleared() throws Exception {
        sql(ON);
        try (var held = holdHosts()) {
            var pending = postLater(HOST, poll(1, List.of()));

            LockWaits.awaitBlockedBy(jdbcUrl(), LockWaits.backendOf(held.connection()));
            try (var handle = held.connection().createStatement()) {
                handle.execute("UPDATE hosts SET overbook_percent = NULL, overbook_jobs = NULL");
            }
            held.release();

            assertThat(answer(pending.join()).overbookPercent()).isEqualTo(Option.none());
        }
        assertThat(query(PAIR)).isEqualTo("none/none");
    }
}
