package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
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

/// The run time of an ingested run, the history of the small slot's forecast: only a run whose tests gave a verdict leaves one.
class RunSecondsHttpTest extends AgentsTestBase {
    private static final String TICKET = "held00000000";
    private static final Option<String> START = Option.some("2026-12-03T10:00:00Z");
    private static final Option<String> END = Option.some("2026-12-03T10:02:05Z");

    @Test
    void aPassedRun_leavesItsSeconds() throws Exception {
        ingest(Exit.Exited.exited(0), Counts.none(), START, END);

        assertThat(seconds()).isEqualTo("125");
    }

    @Test
    void aRunWithFailedTests_leavesItsSeconds() throws Exception {
        var failed = Counts.counts(Counts.PluginCount.pluginCount(3, 1), Counts.PluginCount.pluginCount(0, 0));

        ingest(Exit.Exited.exited(1), failed, START, END);

        assertThat(seconds()).isEqualTo("125");
    }

    @Test
    void aKilledRun_leavesNone() throws Exception {
        ingest(Exit.Oom.oom(), Counts.none(), START, END);

        assertThat(seconds()).isEqualTo("none");
    }

    @Test
    void aTimedOutRun_leavesNone() throws Exception {
        ingest(Exit.Timeout.timeout(), Counts.none(), START, END);

        assertThat(seconds()).isEqualTo("none");
    }

    /// The run-time hint of a later submit (temper#625) finds a timed-out run by this.
    @Test
    void aTimedOutRun_saysSoInItsRow() throws Exception {
        ingest(Exit.Timeout.timeout(), Counts.none(), START, END);

        assertThat(query("SELECT state_detail->>'verdict' FROM tickets WHERE id = '" + TICKET + "'")).isEqualTo("FAILED(timeout)");
    }

    @Test
    void aLostRun_leavesNone() throws Exception {
        ingest(Exit.Lost.lost(LostReason.UNIT_VANISHED), Counts.none(), START, END);

        assertThat(seconds()).isEqualTo("none");
    }

    @Test
    void aRunWithoutAStart_leavesNone() throws Exception {
        ingest(Exit.Exited.exited(0), Counts.none(), Option.none(), END);

        assertThat(seconds()).isEqualTo("none");
    }

    @Test
    void aRunThatEndsBeforeItStarts_leavesNone() throws Exception {
        ingest(Exit.Exited.exited(0), Counts.none(), END, START);

        assertThat(seconds()).isEqualTo("none");
    }

    @Test
    void theAcceptOfASlotOffer_recordsTheStart_once_andTheSealKeepsIt() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(TICKET, "OFFERED", offered(HOST_A, 1, 1, 0).replace("}", ",\"slot\":true}"), 1);

        post(HOST_A, poll(1, List.of(accepted(TICKET, 1))));
        var first = slotStart();
        post(HOST_A, poll(1, List.of(accepted(TICKET, 1))));

        assertThat(first).isNotEqualTo("none");
        assertThat(slotStart()).isEqualTo(first);

        upload(Exit.Exited.exited(0), Counts.none(), START, END);

        assertThat(query("SELECT state FROM tickets WHERE id = '" + TICKET + "'")).isEqualTo("INGESTED");
        assertThat(slotStart()).isEqualTo(first);
        assertTheNumbersOfTheFirstDays();
    }

    /// The numbers of the first days: per day the jobs the slot started and how many ran over 5 and over 10 minutes (the end is
    /// the record's), and the tickets the slot held up with the time to their start.
    private void assertTheNumbersOfTheFirstDays() throws Exception {
        sql("UPDATE tickets SET slot_started_at = '2026-12-03T09:55:00Z', slot_held_at = '2026-12-03T09:54:00Z' WHERE id = '" + TICKET + "'");

        assertThat(query("SELECT string_agg(concat_ws('|', day, started, over5, over10, ended), ';' ORDER BY day) FROM (SELECT"
                         + " (t.slot_started_at AT TIME ZONE 'UTC')::date AS day, count(*) AS started,"
                         + " count(*) FILTER (WHERE e.ended - t.slot_started_at > interval '5 minutes') AS over5,"
                         + " count(*) FILTER (WHERE e.ended - t.slot_started_at > interval '10 minutes') AS over10, count(e.ended) AS ended"
                         + " FROM tickets t LEFT JOIN records r ON r.id = t.id CROSS JOIN LATERAL"
                         + " (SELECT (convert_from(r.raw, 'UTF8')::jsonb ->> 'ended_at')::timestamptz AS ended) e"
                         + " WHERE t.slot_started_at IS NOT NULL GROUP BY 1) numbers")).isEqualTo("2026-12-03|1|1|0|1");
        assertThat(query("SELECT concat_ws('|', count(*), count(started), max(extract(epoch FROM started - slot_held_at))::bigint)"
                         + " FROM (SELECT t.slot_held_at, coalesce(t.slot_started_at, (convert_from(r.raw, 'UTF8')::jsonb ->> 'started_at')::timestamptz)"
                         + " AS started FROM tickets t LEFT JOIN records r ON r.id = t.id WHERE t.slot_held_at IS NOT NULL) held"))
            .isEqualTo("1|1|60");
    }

    @Test
    void anOrdinaryAccept_recordsNoSlotStart() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(TICKET, "OFFERED", offered(HOST_A, 1, 1, 0), 1);

        post(HOST_A, poll(1, List.of(accepted(TICKET, 1))));

        assertThat(query("SELECT state FROM tickets WHERE id = '" + TICKET + "'")).isEqualTo("RUNNING");
        assertThat(slotStart()).isEqualTo("none");
    }

    private String slotStart() throws Exception {
        return query("SELECT coalesce(slot_started_at::text, 'none') FROM tickets WHERE id = '" + TICKET + "'");
    }

    private void ingest(Exit exit, Counts counts, Option<String> started, Option<String> ended) throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(TICKET, "RUNNING", running(HOST_A, 1), 1);
        upload(exit, counts, started, ended);
    }

    private void upload(Exit exit, Counts counts, Option<String> started, Option<String> ended) throws Exception {
        var at = UtcInstant.fromWire("2026-12-03T10:00:00Z");
        var record = TicketRecord.ticketRecord(TicketId.fromWire(TICKET), Option.none(), HOST_A, 1, "v1", at, started.map(UtcInstant::fromWire),
                                               ended.map(UtcInstant::fromWire), Option.some(at), Option.none(), exit,
                                               exit instanceof Exit.Exited exited ? Option.some(exited.rc()) : Option.none(), false,
                                               WindowKills.NONE, WindowDeltas.quiet(), counts, ManifestResult.unspecified(),
                                               Summary.empty(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none(),
                                               Option.none(), Option.none(), Option.none(), Option.none())
                                 .unwrap();
        var json = Wire.MAPPER.writeAsString(record).unwrap();
        var archive = archive();
        var sealed = json.substring(0, json.length() - 1) + ",\"archive\":{\"sha256\":\"" + sha256(archive) + "\",\"size\":" + archive.length
                     + "}}";

        post(HOST_A, sealedPoll(1, TICKET, hashOf(sealed)));
        assertThat(uploadRecord(keyOf(HOST_A), TICKET, sealed).statusCode()).isEqualTo(201);
    }

    private String seconds() throws Exception {
        return query("SELECT coalesce(run_seconds::text, 'none') FROM tickets WHERE id = '" + TICKET + "'");
    }
}
