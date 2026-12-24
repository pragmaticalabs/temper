package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ShapeKey;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;

/// #576: an ingested run leaves its evidence for the bookings of later runs of its shape.
class RunEvidenceHttpTest extends AgentsTestBase {
    private static final WindowDeltas OWN_KILL = WindowDeltas.windowDeltas(1, List.of(), 0, 1, 1, 0, 0, false, false);
    private static final String TICKET = "held00000000";
    private static final long GIB = 1L << 30;

    @Test
    void aPassedRun_leavesItsPinnedPeakUnderItsShape() throws Exception {
        ingest(spec().asked(), Exit.Exited.exited(0), Option.some(3 * GIB), Option.some(0L));

        assertThat(column("shape_key")).isEqualTo(ShapeKey.shapeKey(spec()).text());
        assertThat(column("run_use")).isEqualTo("" + 3 * GIB);
        assertThat(column("run_complete")).isEqualTo("true");
        assertThat(column("run_own_limit")).isEqualTo("false");
        assertThat(column("run_below_asked")).isEqualTo("false");
        assertThat(column("run_ended_at")).isNotEqualTo("none");
        assertThat(column("run_asked")).isEqualTo("" + spec().asked());
        assertThat(column("run_sampled_max")).isEqualTo("" + 3 * GIB);
    }

    @Test
    void aRunThatHitItsOwnLimit_countsWithTheLimitItRanUnder() throws Exception {
        ingest(2 * GIB, Exit.Exited.exited(1), Option.some(GIB), Option.some(1L));

        assertThat(column("run_use")).isEqualTo("" + 2 * GIB);
        assertThat(column("run_complete")).isEqualTo("false");
        assertThat(column("run_own_limit")).isEqualTo("true");
        assertThat(column("run_below_asked")).isEqualTo("true");
        assertThat(column("run_sampled_max")).isEqualTo("" + GIB);
    }

    @Test
    void aRunThatEndedRed_isStoredAsIncomplete() throws Exception {
        ingest(8 * GIB, Exit.Exited.exited(1), Option.some(GIB), Option.some(0L));

        assertThat(column("run_use")).isEqualTo("" + GIB);
        assertThat(column("run_complete")).isEqualTo("false");
    }

    @Test
    void aReadingOfZero_isStoredAsNoReading() throws Exception {
        ingest(8 * GIB, Exit.Exited.exited(0), Option.some(0L), Option.some(0L));

        assertThat(column("run_use")).isEqualTo("none");
        assertThat(column("run_sampled_max")).isEqualTo("none");
    }

    @Test
    void aRunLostBelowAsked_isBookedAgainAtAsked() throws Exception {
        ingest(2 * GIB, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.some(GIB), Option.none());

        assertThat(query("SELECT budget::text FROM tickets WHERE rebook_of = '" + TICKET + "'")).isEqualTo("" + spec().asked());
    }

    @Test
    void aLostRun_isNoEvidence() throws Exception {
        ingest(8 * GIB, Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.some(3 * GIB), Option.none());

        assertThat(column("run_use")).isEqualTo("none");
    }

    /// The query the lead reads the shadow period with: the runs with history, and those that used more than their learned booking.
    @Test
    void theShadowShare_countsARunAboveItsLearnedBooking() throws Exception {
        ingest(8 * GIB, Exit.Exited.exited(0), Option.some(3 * GIB), Option.some(0L));
        sql("UPDATE tickets SET budget_learned = " + 2 * GIB + " WHERE id = '" + TICKET + "'");
        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail, shape_key,"
            + " run_use, run_complete, run_ended_at) SELECT 'past00000001', spec, 5, submitted_at, deadline, 1, source, 0, 'PAST', '{}'::jsonb,"
            + " shape_key, 1, true, submitted_at - interval '1 hour' FROM tickets WHERE id = '" + TICKET + "'");

        assertThat(query("WITH ended AS (SELECT t.budget_learned, t.run_use, t.run_own_limit, EXISTS (SELECT 1 FROM tickets p WHERE"
                         + " md5(p.shape_key) = md5(t.shape_key) AND p.shape_key = t.shape_key AND p.run_complete AND"
                         + " p.run_ended_at < t.submitted_at) AS with_history FROM tickets t WHERE t.run_use IS NOT NULL AND"
                         + " t.budget_learned IS NOT NULL) SELECT count(*) FILTER (WHERE run_own_limit OR run_use > budget_learned)"
                         + " || '/' || count(*) FROM ended WHERE with_history")).isEqualTo("1/1");
    }

    /// 2 kills in 51 runs are more than 2 %: the mode is off, with its cause, and the alarm names it.
    @Test
    void moreThanTwoPercentKills_ofFiftyRuns_switchTheModeOff() throws Exception {
        modeOn("now() - interval '1 minute'");
        pastRuns(49, false, "now()");
        pastRuns(1, true, "now()");

        ingest(2 * GIB, Exit.Exited.exited(1), Option.some(GIB), Option.some(1L));

        assertThat(query("SELECT mode FROM booking_mode")).isEqualTo("off");
        assertThat(query("SELECT off_cause FROM booking_mode")).isEqualTo("2 of 51 runs booked below asked hit their own limit");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains("booking-switched-off");
    }

    @Test
    void twoKillsInFortyNineRuns_leaveTheModeOn() throws Exception {
        modeOn("now() - interval '1 minute'");
        pastRuns(47, false, "now()");
        pastRuns(1, true, "now()");

        ingest(2 * GIB, Exit.Exited.exited(1), Option.some(GIB), Option.some(1L));

        assertThat(query("SELECT mode FROM booking_mode")).isEqualTo("on");
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).doesNotContain("booking-switched-off");
    }

    @Test
    void killsFromBeforeTheModeWasSet_doNotCount() throws Exception {
        modeOn("now() - interval '1 minute'");
        pastRuns(60, true, "now() - interval '2 minutes'");
        pastRuns(50, false, "now()");

        ingest(2 * GIB, Exit.Exited.exited(1), Option.some(GIB), Option.some(1L));

        assertThat(query("SELECT mode FROM booking_mode")).isEqualTo("on");
    }

    /// A run booked at asked says nothing about the learned bookings, so its kill does not count against them.
    @Test
    void killsOfRunsBookedAtAsked_doNotCount() throws Exception {
        modeOn("now() - interval '1 minute'");
        pastRuns(60, true, "now()");
        sql("UPDATE tickets SET run_below_asked = false WHERE run_own_limit");
        pastRuns(50, false, "now()");

        ingest(2 * GIB, Exit.Exited.exited(1), Option.some(GIB), Option.some(1L));

        assertThat(query("SELECT mode FROM booking_mode")).isEqualTo("on");
    }

    @Test
    void killsFromBeforeTheUtcDay_doNotCount() throws Exception {
        modeOn("now() - interval '3 days'");
        pastRuns(60, true, "now() - interval '25 hours'");

        ingest(2 * GIB, Exit.Exited.exited(1), Option.some(GIB), Option.some(1L));

        assertThat(query("SELECT mode FROM booking_mode")).isEqualTo("on");
    }

    /// #577's re-book, pinned for the mode: a learned booking that was too small is booked again at what was asked.
    @Test
    void modeOn_aRunBookedBelowAskedAndKilledByItsOwnLimit_isBookedAgainAtAsked() throws Exception {
        modeOn("now()");

        ingest(2 * GIB, Exit.Exited.exited(1), Option.some(GIB), Option.some(1L));

        assertThat(query("SELECT budget::text FROM tickets WHERE rebook_of = '" + TICKET + "'")).isEqualTo("" + spec().asked());
    }

    private void modeOn(String setAt) throws Exception {
        sql("INSERT INTO booking_mode(mode, set_at) VALUES ('on', " + setAt + ")");
    }

    /// `count` ended runs that were booked below asked.
    private void pastRuns(int count, boolean killed, String endedAt) throws Exception {
        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail, run_own_limit,"
            + " run_below_asked, run_ended_at) SELECT 'r" + killed + "' || n, '{}'::jsonb, 5, now(), now(), 1, 'source', 0, 'PAST',"
            + " '{}'::jsonb, " + killed + ", true, " + endedAt + " FROM generate_series(1, " + count + ") n");
    }

    /// A ticket booked `budget`, sealed by HOST_A with a record of `exit` carrying `pinned` and `ownKills`. The agent reads the window and
    /// `ownKills` from the same copy of `memory.events`, so a record with an own kill has the window `own` (every live record does).
    private void ingest(long budget, Exit exit, Option<Long> pinned, Option<Long> ownKills) throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(TICKET, "RUNNING", running(HOST_A, 1), 1);
        sql("UPDATE tickets SET budget = " + budget + " WHERE id = '" + TICKET + "'");
        var killed = ownKills.filter(kills -> kills > 0).isPresent();
        var at = UtcInstant.fromWire("2026-12-03T10:00:00Z");
        var record = TicketRecord.ticketRecord(TicketId.fromWire(TICKET), Option.none(), HOST_A, 1, "v1", at, Option.some(at), Option.some(at),
                                               Option.some(at), Option.none(), exit,
                                               exit instanceof Exit.Exited exited ? Option.some(exited.rc()) : Option.none(), false,
                                               killed ? WindowKills.OWN : WindowKills.NONE, killed ? OWN_KILL : WindowDeltas.quiet(),
                                               Counts.none(), ManifestResult.unspecified(),
                                               Summary.empty(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none(),
                                               Option.none(), pinned, Option.none(), ownKills)
                                  .unwrap();
        var json = Wire.MAPPER.writeAsString(record).unwrap();
        var archive = archive();
        var sealed = json.substring(0, json.length() - 1) + ",\"archive\":{\"sha256\":\"" + sha256(archive) + "\",\"size\":" + archive.length
                     + "}}";

        post(HOST_A, sealedPoll(1, TICKET, hashOf(sealed)));
        assertThat(uploadRecord(keyOf(HOST_A), TICKET, sealed).statusCode()).isEqualTo(201);
    }

    private String column(String name) throws Exception {
        return query("SELECT coalesce(" + name + "::text, 'none') FROM tickets WHERE id = '" + TICKET + "'");
    }
}
