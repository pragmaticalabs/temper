package org.pragmatica.temper.v2.temperd.agents;

import java.sql.SQLException;
import java.sql.ResultSet;
import java.sql.DriverManager;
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

    @Test
    void theSlotCandidates_areTheSmallTicketsTheSlotCanTake() throws Exception {
        smallTicket("fits00000001");
        smallTicket("wide00000001");
        sql("UPDATE tickets SET budget = 101 WHERE id = 'wide00000001'");
        smallTicket("pin000000001");
        sql("UPDATE tickets SET pin = '" + HOST_B + "' WHERE id = 'pin000000001'");
        insertTicket("plain0000001", "WAITING", "{}", 0);
        smallTicket("lost00000001");

        try (var connection = DriverManager.getConnection(jdbcUrl());
             var statement = connection.prepareStatement("SELECT t.id FROM tickets t" + PollTransaction.SLOT_FITTING)) {
            statement.setString(1, HOST_A);
            statement.setLong(2, 100);
            statement.setString(3, "lost00000001");

            assertThat(ids(statement.executeQuery())).containsExactly("fits00000001");
        }
    }

    @Test
    void slotHeldAt_isWrittenOnlyWhereItIsNull_andALockedRowIsSkipped() throws Exception {
        insertTicket("held00000001", "WAITING", "{}", 0);
        insertTicket("held00000002", "WAITING", "{}", 0);
        insertTicket("held00000003", "WAITING", "{}", 0);
        sql("UPDATE tickets SET slot_held_at = '2026-01-01T00:00:00Z' WHERE id = 'held00000002'");

        try (var held = holdRows("SELECT 1 FROM tickets WHERE id = 'held00000003' FOR UPDATE")) {
            write("held00000001,held00000002,held00000003");
            held.release();
        }

        assertThat(query("SELECT string_agg(coalesce(to_char(slot_held_at AT TIME ZONE 'UTC', 'YYYY'), 'none'), ',' ORDER BY id) FROM tickets"))
            .isEqualTo("2026,2026,none");
        assertThat(query("SELECT to_char(slot_held_at AT TIME ZONE 'UTC', 'MM-DD') FROM tickets WHERE id = 'held00000002'")).isEqualTo("01-01");
    }

    /// The numbers of the first days: how long the runs forecast as small took, and how long the tickets the slot held up waited for
    /// their start. A ticket has a start here only when its run gave a verdict of the tests.
    @Test
    void theNumbersOfTheFirstDays_areReadFromTheTickets() throws Exception {
        insertTicket("num000000001", "WAITING", "{}", 0);
        insertTicket("num000000002", "WAITING", "{}", 0);
        sql("UPDATE tickets SET slot_small = true, run_seconds = 700, run_ended_at = '2026-12-26T10:20:00Z',"
            + " slot_held_at = '2026-12-26T10:00:00Z' WHERE id = 'num000000001'");
        sql("UPDATE tickets SET slot_small = true, run_seconds = 100, run_ended_at = '2026-12-26T11:00:00Z' WHERE id = 'num000000002'");

        assertThat(query("SELECT string_agg(concat_ws('|', day, runs, over5, over10), ';' ORDER BY day) FROM (SELECT"
                         + " ((run_ended_at - make_interval(secs => run_seconds)) AT TIME ZONE 'UTC')::date AS day, count(*) AS runs,"
                         + " count(*) FILTER (WHERE run_seconds > 300) AS over5, count(*) FILTER (WHERE run_seconds > 600) AS over10"
                         + " FROM tickets WHERE slot_small AND run_seconds IS NOT NULL GROUP BY 1) numbers")).isEqualTo("2026-12-26|2|1|1");
        assertThat(query("SELECT concat_ws('|', count(*), count(run_seconds),"
                         + " max(extract(epoch FROM run_ended_at - make_interval(secs => run_seconds) - slot_held_at))::bigint)"
                         + " FROM tickets WHERE slot_held_at IS NOT NULL")).isEqualTo("1|1|500");
    }

    private void write(String ids) throws SQLException {
        try (var connection = DriverManager.getConnection(jdbcUrl());
             var statement = connection.prepareStatement(PollTransaction.HELD_BY_SLOT)) {
            statement.setString(1, "2026-12-26T10:00:00Z");
            statement.setString(2, ids);
            statement.setQueryTimeout(5);
            statement.executeUpdate();
        }
    }

    private static List<String> ids(ResultSet rows) throws SQLException {
        var ids = new ArrayList<String>();

        while (rows.next()) {
            ids.add(rows.getString(1));
        }
        return ids;
    }
}
