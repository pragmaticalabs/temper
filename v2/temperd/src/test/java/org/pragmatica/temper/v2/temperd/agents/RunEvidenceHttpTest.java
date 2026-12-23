package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.LearnedBooking;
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
    private static final String TICKET = "held00000000";
    private static final long GIB = 1L << 30;

    @Test
    void aPassedRun_leavesItsPinnedPeakUnderItsShape() throws Exception {
        ingest(8 * GIB, Exit.Exited.exited(0), Option.some(3 * GIB), Option.some(0L));

        assertThat(column("shape_key")).isEqualTo(ShapeKey.shapeKey(spec()).text());
        assertThat(column("run_use")).isEqualTo("" + 3 * GIB);
        assertThat(column("run_own_limit")).isEqualTo("false");
        assertThat(column("run_below_asked")).isEqualTo("false");
        assertThat(column("run_ended_at")).isNotEqualTo("none");
        assertThat(column("run_asked")).isEqualTo("" + LearnedBooking.asked(spec()));
        assertThat(column("run_sampled_max")).isEqualTo("" + 3 * GIB);
    }

    @Test
    void aRunThatHitItsOwnLimit_countsWithTheLimitItRanUnder() throws Exception {
        ingest(2 * GIB, Exit.Exited.exited(1), Option.some(GIB), Option.some(1L));

        assertThat(column("run_use")).isEqualTo("" + 2 * GIB);
        assertThat(column("run_own_limit")).isEqualTo("true");
        assertThat(column("run_below_asked")).isEqualTo("true");
        assertThat(column("run_sampled_max")).isEqualTo("" + GIB);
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
            + " run_use, run_ended_at) SELECT 'past00000001', spec, 5, submitted_at, deadline, 1, source, 0, 'PAST', '{}'::jsonb,"
            + " shape_key, 1, submitted_at - interval '1 hour' FROM tickets WHERE id = '" + TICKET + "'");

        assertThat(query("WITH ended AS (SELECT t.budget_learned, t.run_use, t.run_own_limit, EXISTS (SELECT 1 FROM tickets p WHERE"
                         + " md5(p.shape_key) = md5(t.shape_key) AND p.shape_key = t.shape_key AND p.run_use IS NOT NULL AND"
                         + " p.run_ended_at < t.submitted_at) AS with_history FROM tickets t WHERE t.run_use IS NOT NULL AND"
                         + " t.budget_learned IS NOT NULL) SELECT count(*) FILTER (WHERE run_own_limit OR run_use > budget_learned)"
                         + " || '/' || count(*) FROM ended WHERE with_history")).isEqualTo("1/1");
    }

    /// A ticket booked `budget`, sealed by HOST_A with a record of `exit` carrying `pinned` and `ownKills`.
    private void ingest(long budget, Exit exit, Option<Long> pinned, Option<Long> ownKills) throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(TICKET, "RUNNING", running(HOST_A, 1), 1);
        sql("UPDATE tickets SET budget = " + budget + " WHERE id = '" + TICKET + "'");
        var at = UtcInstant.fromWire("2026-12-03T10:00:00Z");
        var record = TicketRecord.ticketRecord(TicketId.fromWire(TICKET), Option.none(), HOST_A, 1, "v1", at, Option.some(at), Option.some(at),
                                               Option.some(at), Option.none(), exit,
                                               exit instanceof Exit.Exited exited ? Option.some(exited.rc()) : Option.none(), false,
                                               WindowKills.NONE, WindowDeltas.quiet(), Counts.none(), ManifestResult.unspecified(),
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
