package org.pragmatica.temper.v2.temperd.agents;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;

import static org.assertj.core.api.Assertions.assertThat;

/// C-QUEUE-CONVOY (v2), G-S4, the lock half of the invariant "O(1) work under any lock per acquisition": a poll locks the polling host's own
/// row and the rows it offers, never another host's row and never the waiting rows it does not offer. Breaking input: another transaction holds
/// a lock the poll must not need (another host's row, the oldest waiting rows) while a host polls with a free slot and 200 tickets waiting; the
/// poll must answer within [#WAIT_SECONDS] with the oldest ticket nobody holds. A poll that locks every `hosts` row or every `WAITING` row waits
/// for the holder and the test fails by its assertion (the holder is released afterwards, so the waiter ends).
class PollLocksStayBoundedHttpTest extends AgentsTestBase {
    private static final long WAIT_SECONDS = 10;
    private static final int WAITING = 200;

    @Test
    void poll_ofOneHost_doesNotWaitForAnotherHostsRow() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        insertWaiting(WAITING);

        try (var held = holdRows("SELECT name FROM hosts WHERE name = '" + HOST_B + "' FOR UPDATE")) {
            var response = answeredWhileHeld(held, postLater(HOST_A, pollFree(1, 1, List.of())));

            assertThat(offeredIds(answer(response))).containsExactly(idOf(1));
        }
    }

    @Test
    void poll_withTwoHundredWaiting_doesNotWaitForWaitingRowsItDoesNotOffer() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertWaiting(WAITING);

        try (var held = holdRows("SELECT id FROM tickets WHERE id IN ('" + idOf(1) + "', '" + idOf(2) + "', '" + idOf(3) + "') FOR UPDATE")) {
            var response = answeredWhileHeld(held, postLater(HOST_A, pollFree(1, 1, List.of())));

            assertThat(offeredIds(answer(response))).as("the oldest waiting ticket nobody holds").containsExactly(idOf(4));
        }
    }

    @Test
    void poll_withTwoHundredWaitingBehindWiderOnes_offersTheOldestThatFits() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertWaiting(WAITING);
        // wider than every host's H_nominal (1000): they reserve nothing (F14), they only wait, so the walk passes them (a wider ticket that a host
        // could hold would reserve the polling host, and rightly offer nothing behind it)
        sql("UPDATE tickets SET budget = 2000 WHERE id <= '" + idOf(150) + "'");

        var answer = answer(post(HOST_A, pollFree(1, 1, List.of())));

        assertThat(offeredIds(answer)).as("past the scan cap of the head: the oldest ticket that fits the free slot").containsExactly(idOf(151));
    }

    /// C-V277-R1 item 3: the oldest-first order comes from the query's ORDER BY, not from where the rows happen to sit in the table. The 200 tickets are
    /// stored newest first (the heap order is the reverse of the walk order), so a read of "the first K rows" offers the 64 newest and not the oldest.
    /// The partial index `tickets_waiting_order` is dropped for this test: with it the planner can return the rows in the walk's order whatever the query
    /// says (the first run of this test under a query with no ORDER BY passed for that reason).
    @Test
    void poll_withTheQueueStoredNewestFirst_offersTheOldestTicket() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        sql("DROP INDEX tickets_waiting_order");
        insertWaitingNewestFirst(WAITING);

        var answer = answer(post(HOST_A, pollFree(1, 1, List.of())));

        assertThat(offeredIds(answer)).as("heap order differs from the walk order: the oldest ticket still comes first").containsExactly(idOf(1));
    }

    /// Two hosts with a free slot poll at once for ONE waiting ticket, over and over: exactly one of them is offered it, every round (the
    /// grant is one atomic claim of the row, so no grant depends on one poll winning a race it can lose twice).
    @Test
    void polls_ofTwoHostsAtOnce_offerOneTicketToExactlyOneHost() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        insertWaiting(1);

        for (var round = 0; round < 30; round++) {
            sql("UPDATE tickets SET state = 'WAITING', state_detail = '{}'::jsonb WHERE id = '" + idOf(1) + "'");
            var answers = postTogether(List.of(HOST_A, HOST_B), List.of(pollFree(1, 1, List.of()), pollFree(1, 1, List.of())));
            var offers = answers.stream().mapToInt(response -> offeredIds(answer(response)).size()).sum();

            assertThat(offers).as("round %s: offers made for one waiting ticket", round).isEqualTo(1);
            assertThat(query("SELECT state FROM tickets WHERE id = '" + idOf(1) + "'")).isEqualTo("OFFERED");
        }
    }

    private static HttpResponse<String> answeredWhileHeld(HeldLock held, CompletableFuture<HttpResponse<String>> pending) throws Exception {
        try {
            return pending.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            held.release();
            pending.join();
            throw new AssertionError("the poll was still waiting for a lock it must not need after " + WAIT_SECONDS + " s");
        }
    }

    private static List<String> offeredIds(AnswerBody answer) {
        return answer.offers().stream().map(offer -> offer.id().value()).toList();
    }

    /// The id of the `index`-th oldest of the tickets [#insertWaiting] made (1-based, 12 symbols).
    static String idOf(int index) {
        return String.format("w%011d", index);
    }

    /// `count` plain `WAITING` tickets of budget 1, priority 5, oldest first: ticket 1 was submitted `count` seconds ago, ticket `count` one second ago.
    void insertWaiting(int count) throws Exception {
        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail)"
            + " SELECT 'w' || lpad(g::text, 11, '0'), '" + Wire.MAPPER.writeAsString(spec()).unwrap() + "'::jsonb, 5,"
            + " now() - ((" + count + " - g + 1) * interval '1 second'), now() + interval '1 hour', 1, 'source-sha256', 0, 'WAITING', '{}'::jsonb"
            + " FROM generate_series(1, " + count + ") g");
    }

    /// The tickets of [#insertWaiting], inserted in the reverse order (ticket `count`, the newest, sits first in the table).
    void insertWaitingNewestFirst(int count) throws Exception {
        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail)"
            + " SELECT 'w' || lpad(g::text, 11, '0'), '" + Wire.MAPPER.writeAsString(spec()).unwrap() + "'::jsonb, 5,"
            + " now() - ((" + count + " - g + 1) * interval '1 second'), now() + interval '1 hour', 1, 'source-sha256', 0, 'WAITING', '{}'::jsonb"
            + " FROM generate_series(" + count + ", 1, -1) g");
    }
}
