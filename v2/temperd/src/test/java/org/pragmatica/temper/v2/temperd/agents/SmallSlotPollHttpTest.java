package org.pragmatica.temper.v2.temperd.agents;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.poll.PollBody;

import static org.assertj.core.api.Assertions.assertThat;

/// The small slot at the poll: the switch in the answer, the offer of a small ticket to a full host, and the count of the tickets that only
/// the slot holds up.
class SmallSlotPollHttpTest extends AgentsTestBase {
    private static final String SMALL = "smal00000001";

    @BeforeEach
    void hosts() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
    }

    private void switchOn(String host) throws Exception {
        sql("UPDATE hosts SET small_slot = true WHERE name = '" + host + "'");
    }

    private void smallTicket(String id) throws Exception {
        insertTicket(id, "WAITING", "{}", 0);
        sql("UPDATE tickets SET slot_small = true, priority = 1 WHERE id = '" + id + "'");
    }

    /// A host with nothing free and 100 bytes of room in its slot.
    private static PollBody full(long epoch) {
        return pollFree(epoch, 0, List.of()).withSlotFree(Option.some(100L));
    }

    @Test
    void theAnswer_statesTheSwitch_onlyWhenItIsOn() throws Exception {
        assertThat(post(HOST_A, poll(1, List.of())).body()).contains("\"answer_seq\"").doesNotContain("small_slot");

        switchOn(HOST_A);
        assertThat(post(HOST_A, poll(1, List.of())).body()).contains("\"small_slot\":true");

        sql("UPDATE hosts SET small_slot = false");
        assertThat(post(HOST_A, poll(1, List.of())).body()).doesNotContain("small_slot");
    }

    @Test
    void aRowFromBeforeTheSchema_isOfferedAsBefore() throws Exception {
        insertTicket(SMALL, "WAITING", "{}", 0);
        switchOn(HOST_A);

        var offers = answer(post(HOST_A, poll(1, List.of()))).offers();

        assertThat(offers).extracting(offer -> offer.id().toString()).hasSize(1);
        assertThat(offers.getFirst().slot()).isEqualTo(Option.none());
        assertThat(query("SELECT coalesce(state_detail->>'slot', 'none') FROM tickets WHERE id = '" + SMALL + "'")).isEqualTo("none");
    }

    /// Needs the controller rules of the small slot.
    @Test
    void aFullHostWithTheSwitch_isOfferedASmallTicket_throughTheSlot() throws Exception {
        switchOn(HOST_A);
        smallTicket(SMALL);

        var offers = answer(post(HOST_A, full(1))).offers();

        assertThat(offers).hasSize(1);
        assertThat(offers.getFirst().slot()).isEqualTo(Option.some(true));
        assertThat(query("SELECT state || '/' || coalesce(state_detail->>'slot', 'none') FROM tickets WHERE id = '" + SMALL + "'"))
            .isEqualTo("OFFERED/true");
    }

    /// Needs the controller rules of the small slot.
    @Test
    void aHostWithoutTheSwitch_getsNoSlotOffer() throws Exception {
        smallTicket(SMALL);

        assertThat(answer(post(HOST_A, full(1))).offers()).isEmpty();
    }

    /// Needs the controller rules of the small slot.
    @Test
    void sixtyFourLargerTicketsAhead_doNotHideASmallOne() throws Exception {
        switchOn(HOST_A);
        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail) SELECT"
            + " 'large' || lpad(n::text, 7, '0'), '" + Wire.MAPPER.writeAsString(spec()).unwrap() + "'::jsonb, 9, now(), now()"
            + " + interval '1 hour', 50, 'source-sha256', 0, 'WAITING', '{}'::jsonb FROM generate_series(1, 64) n");
        smallTicket(SMALL);

        var offers = answer(post(HOST_A, full(1))).offers();

        assertThat(offers).extracting(offer -> offer.id().toString()).containsExactly(SMALL);
    }

    /// Needs the controller rules of the small slot.
    @Test
    void twoHostsPollingAtOnce_doNotBothGetTheSameSmallTicket() throws Exception {
        insertHost(HOST_B, "ACTIVE", 1);
        switchOn(HOST_A);
        switchOn(HOST_B);

        for (var round = 0; round < 10; round++) {
            var id = "race000000%02d".formatted(round);

            smallTicket(id);
            var offered = new ArrayList<String>();

            for (var response : postTogether(List.of(HOST_A, HOST_B), List.of(full(1), full(1)))) {
                assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
                answer(response).offers().forEach(offer -> offered.add(offer.id().toString()));
            }

            assertThat(offered.stream().filter(offer -> offer.contains(id))).hasSize(1);
            sql("UPDATE tickets SET state = 'PAST', state_detail = '{}'::jsonb WHERE id = '" + id + "'");
        }
    }

    /// Needs the controller rules of the small slot: a ticket that fits the host but for the slot job's memory is marked, once.
    @Test
    void aTicketHeldUpByTheSlot_isMarkedOnce() throws Exception {
        switchOn(HOST_A);
        insertTicket("run000000001", "RUNNING", "{\"host\":\"" + HOST_A + "\",\"epoch\":1,\"cancel_requested\":false,\"slot\":true}", 1);
        sql("UPDATE tickets SET budget = 60 WHERE id = 'run000000001'");
        insertTicket("held00000001", "WAITING", "{}", 0);
        sql("UPDATE tickets SET budget = 70 WHERE id = 'held00000001'");
        var free = pollFree(1, 30, List.of(accepted("run000000001", 1))).withSlotFree(Option.some(40L));

        post(HOST_A, free);
        var first = query("SELECT coalesce(slot_held_at::text, 'none') FROM tickets WHERE id = 'held00000001'");

        post(HOST_A, free);

        assertThat(first).isNotEqualTo("none");
        assertThat(query("SELECT slot_held_at::text FROM tickets WHERE id = 'held00000001'")).isEqualTo(first);
    }
}
