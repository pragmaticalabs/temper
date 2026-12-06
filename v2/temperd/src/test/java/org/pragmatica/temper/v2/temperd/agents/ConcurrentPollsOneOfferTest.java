package org.pragmatica.temper.v2.temperd.agents;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 Invariant B, "One runner", breaking input "two polls racing for one offer": every ticket is offered to host-a (epoch 1,
/// seq 1) and host-a's accept is sent, in one burst, with host-b's claim of the same `(id, seq)`. What the first test pins is the
/// CAS's host compare: host-b's claim never matches an offer made to host-a, whatever the interleaving, so it cannot tell the
/// poll's locks from their absence. The locks are pinned by [#polls_ofOneHostAtOnce_answerEachSequenceNumberOnce].
class ConcurrentPollsOneOfferTest extends AgentsTestBase {
    private static final int OFFERS = 8;
    private static final int POLLS = 6;
    private static final int ROUNDS = 3;

    @Test
    void polls_ofAnotherHostClaimingTheOffer_areRevokedWhileTheOfferedHostRuns() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);

        var ids = new ArrayList<String>();
        for (var index = 0; index < OFFERS; index++) {
            ids.add("race" + index + "0000000");
            insertTicket("race" + index + "0000000", "OFFERED", offered(HOST_A, 1, 1, 0), 1);
        }
        var accepts = ids.stream().map(id -> accepted(id, 1)).toList();

        var answers = postTogether(List.of(HOST_A, HOST_B), List.of(poll(1, accepts), poll(1, accepts)));

        assertThat(answers).extracting(response -> response.statusCode()).containsExactly(200, 200);
        assertThat(answer(answers.get(0)).running()).extracting(id -> id.value()).containsExactlyInAnyOrderElementsOf(ids);
        assertThat(answer(answers.get(0)).revoked()).isEmpty();
        assertThat(answer(answers.get(1)).running()).isEmpty();
        assertThat(answer(answers.get(1)).revoked()).extracting(id -> id.value()).containsExactlyInAnyOrderElementsOf(ids);
        assertThat(query("SELECT count(*) FROM tickets WHERE state = 'RUNNING' AND state_detail->>'host' = '" + HOST_A + "'"))
                .isEqualTo(String.valueOf(OFFERS));
        assertThat(query("SELECT count(*) FROM tickets WHERE state <> 'RUNNING'")).isEqualTo("0");
    }

    @Test
    void polls_sameHostTwiceAtOnce_areBothAnsweredRunningAndTheRowIsRunningOnce() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("twice0000000", "OFFERED", offered(HOST_A, 1, 1, 0), 1);

        var accepts = List.of(accepted("twice0000000", 1));
        var answers = postTogether(List.of(HOST_A, HOST_A), List.of(poll(1, accepts), poll(1, accepts)));

        assertThat(answers).allSatisfy(response -> assertThat(answer(response).running()).extracting(id -> id.value())
                                                                                        .containsExactly("twice0000000"));
        assertThat(query("SELECT state || '/' || last_seq FROM tickets WHERE id = 'twice0000000'")).isEqualTo("RUNNING/1");
    }

    /// The one-sequence property of the poll's locks: the polls of one host answer `answer_seq` 1..n, each number once. Without the
    /// `hosts FOR UPDATE` two concurrent polls read the same `answer_seq` and both answer (and store) the same next number.
    @Test
    void polls_ofOneHostAtOnce_answerEachSequenceNumberOnce() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);

        var seen = new ArrayList<Long>();
        for (var round = 0; round < ROUNDS; round++) {
            var answers = postTogether(Collections.nCopies(POLLS, HOST_A), Collections.nCopies(POLLS, poll(1, List.of())));

            assertThat(answers).extracting(response -> response.statusCode()).containsOnly(200);
            answers.forEach(response -> seen.add(answer(response).answerSeq()));
        }

        assertThat(seen).containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, POLLS * ROUNDS).boxed().toList());
        assertThat(query("SELECT answer_seq FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo(String.valueOf(POLLS * ROUNDS));
    }
}
