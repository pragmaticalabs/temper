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

    private void ingest(Exit exit, Counts counts, Option<String> started, Option<String> ended) throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(TICKET, "RUNNING", running(HOST_A, 1), 1);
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
